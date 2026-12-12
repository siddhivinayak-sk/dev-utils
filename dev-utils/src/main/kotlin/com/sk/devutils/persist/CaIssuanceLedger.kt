package com.sk.devutils.persist

import com.sk.cryptoutils.app.AppLogger
import com.sk.cryptoutils.crypto.spi.CancellationToken
import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.cert.X509CRL
import java.sql.Connection
import java.sql.SQLException
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import javax.security.auth.x500.X500Principal
import kotlin.concurrent.withLock
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1OctetString
import org.bouncycastle.asn1.ASN1Primitive

internal enum class CaRevocationReason(val code: Int) {
    UNSPECIFIED(0), KEY_COMPROMISE(1), CA_COMPROMISE(2), AFFILIATION_CHANGED(3), SUPERSEDED(4),
    CESSATION_OF_OPERATION(5), CERTIFICATE_HOLD(6), PRIVILEGE_WITHDRAWN(9), AA_COMPROMISE(10)
}

internal data class CaRevocation(val time: Instant, val reason: CaRevocationReason)

internal data class CaIssuanceRecord(
    val operationId: UUID,
    val issuer: String,
    val serial: Long,
    val requestFingerprint: String,
    val caFingerprint: String,
    val certificate: ByteArray,
    val issuedAt: Instant,
    val revocation: CaRevocation? = null
)

internal data class CaCrlRecord(
    val operationId: UUID,
    val issuer: String,
    val caFingerprint: String,
    val number: Long,
    val validDays: Int,
    val encoded: ByteArray
)

internal class CaIssuanceLedger(private val connection: Connection, private val clock: Clock = Clock.systemUTC()) : AutoCloseable {
    private val lock = ReentrantLock()
    private val closing = AtomicBoolean(false)
    private var ready = false

    fun issue(
        ca: X509Certificate,
        operationId: UUID,
        requestFingerprint: String,
        cancellation: CancellationToken,
        create: (BigInteger) -> ByteArray
    ): CaIssuanceRecord = access {
        require(requestFingerprint.matches(FINGERPRINT)) { "Invalid request fingerprint" }
        val issuer = ca.subjectX500Principal.getName(X500Principal.CANONICAL)
        val caFingerprint = caFingerprint(ca)
        require(issuer.isNotBlank()) { "CA subject must not be empty" }
        require(ca.basicConstraints >= 0 && (ca.keyUsage == null || ca.keyUsage.size > 5 && ca.keyUsage[5])) {
            "Issuer must be a certificate-signing CA"
        }
        checkCancelled(cancellation)
        ensureSchema()
        transaction {
            val existing = findInternal(operationId)
            if (existing != null) {
                require(existing.issuer == issuer && existing.requestFingerprint == requestFingerprint &&
                    existing.caFingerprint == caFingerprint) {
                    "Issuance operation ID was already used for a different request"
                }
                return@transaction existing
            }
            connection.prepareStatement("INSERT INTO ca_issuer_serial (issuer_name, next_serial) VALUES (?, 1) ON CONFLICT DO NOTHING").use {
                it.setString(1, issuer)
                it.executeUpdate()
            }
            val serial = connection.prepareStatement("SELECT next_serial FROM ca_issuer_serial WHERE issuer_name = ?").use {
                it.setString(1, issuer)
                it.executeQuery().use { rows -> check(rows.next()) { "CA serial state is unavailable" }; rows.getLong(1) }
            }
            check(serial > 0 && serial < Long.MAX_VALUE) { "CA serial range is exhausted" }
            checkCancelled(cancellation)
            val encoded = create(BigInteger.valueOf(serial)).copyOf()
            require(encoded.isNotEmpty() && encoded.size <= MAX_CERTIFICATE_BYTES) { "Invalid issued certificate size" }
            val input = ByteArrayInputStream(encoded)
            val certificate = CertificateFactory.getInstance("X.509").generateCertificate(input) as? X509Certificate
                ?: throw IllegalArgumentException("Invalid issued certificate")
            require(input.available() == 0 && certificate.encoded.contentEquals(encoded)) { "Issued certificate must be canonical DER" }
            require(certificate.serialNumber == BigInteger.valueOf(serial) && certificate.issuerX500Principal == ca.subjectX500Principal) {
                "Issued certificate has an unexpected issuer or serial"
            }
            certificate.verify(ca.publicKey)
            checkCancelled(cancellation)
            val issuedAt = clock.instant()
            connection.prepareStatement(
                "INSERT INTO ca_issuance (operation_id, issuer_name, serial_number, request_fingerprint, ca_fingerprint, certificate_der, issued_at) VALUES (?, ?, ?, ?, ?, ?, ?)"
            ).use {
                it.setString(1, operationId.toString())
                it.setString(2, issuer)
                it.setLong(3, serial)
                it.setString(4, requestFingerprint)
                it.setString(5, caFingerprint)
                it.setBytes(6, encoded)
                it.setString(7, issuedAt.toString())
                it.executeUpdate()
            }
            connection.prepareStatement("UPDATE ca_issuer_serial SET next_serial = ?, revision = revision + 1 WHERE issuer_name = ?").use {
                it.setLong(1, serial + 1)
                it.setString(2, issuer)
                check(it.executeUpdate() == 1) { "CA serial state was not updated" }
            }
            checkCancelled(cancellation)
            CaIssuanceRecord(operationId, issuer, serial, requestFingerprint, caFingerprint, encoded.copyOf(), issuedAt)
        }
    }

    fun find(operationId: UUID): CaIssuanceRecord? = access {
        ensureSchema()
        findInternal(operationId)
    }

    fun revoke(ca: X509Certificate, operationId: UUID, reason: CaRevocationReason, cancellation: CancellationToken): CaIssuanceRecord = access {
        checkCancelled(cancellation)
        ensureSchema()
        transaction {
            val existing = requireNotNull(findInternal(operationId)) { "Issuance operation was not found" }
            require(existing.caFingerprint == caFingerprint(ca)) { "CA certificate does not match the recorded issuer" }
            val previous = existing.revocation
            if (previous != null) {
                require(previous.reason == reason) { "A different revocation reason is already recorded" }
                return@transaction existing
            }
            val revokedAt = clock.instant().truncatedTo(ChronoUnit.SECONDS)
            check(!revokedAt.isBefore(existing.issuedAt.truncatedTo(ChronoUnit.SECONDS))) { "Revocation time precedes issuance" }
            touchIssuer(existing.issuer)
            connection.prepareStatement(
                "UPDATE ca_issuance SET revoked_at = ?, revocation_reason = ? WHERE operation_id = ? AND revoked_at IS NULL"
            ).use {
                it.setString(1, revokedAt.toString())
                it.setInt(2, reason.code)
                it.setString(3, operationId.toString())
                check(it.executeUpdate() == 1) { "Revocation status was not updated" }
            }
            checkCancelled(cancellation)
            existing.copy(revocation = CaRevocation(revokedAt, reason))
        }
    }

    fun list(issuer: X500Principal, afterSerial: Long = 0, limit: Int = 100): List<CaIssuanceRecord> = access {
        require(afterSerial >= 0 && limit in 1..MAX_PAGE_SIZE) { "Invalid issuance page" }
        ensureSchema()
        connection.prepareStatement(
            "SELECT operation_id, issuer_name, serial_number, request_fingerprint, ca_fingerprint, certificate_der, issued_at, revoked_at, revocation_reason " +
                "FROM ca_issuance WHERE issuer_name = ? AND serial_number > ? ORDER BY serial_number LIMIT ?"
        ).use {
            it.setString(1, issuer.getName(X500Principal.CANONICAL))
            it.setLong(2, afterSerial)
            it.setInt(3, limit)
            it.executeQuery().use { rows -> buildList { while (rows.next()) add(record(rows)) } }
        }
    }

    fun createCrl(
        ca: X509Certificate,
        operationId: UUID,
        validDays: Int,
        cancellation: CancellationToken,
        create: (Long, Instant, Instant, List<CaIssuanceRecord>) -> ByteArray
    ): CaCrlRecord = access {
        require(validDays in 1..365) { "Invalid CRL validity" }
        val issuer = ca.subjectX500Principal.getName(X500Principal.CANONICAL)
        val fingerprint = caFingerprint(ca)
        checkCancelled(cancellation)
        ensureSchema()
        transaction {
            val existing = findCrlInternal(operationId)
            if (existing != null) {
                require(existing.issuer == issuer && existing.caFingerprint == fingerprint && existing.validDays == validDays) {
                    "CRL operation ID was already used for a different request"
                }
                return@transaction existing
            }
            require(issuer.isNotBlank() && ca.basicConstraints >= 0 && (ca.keyUsage == null || ca.keyUsage.size > 6 && ca.keyUsage[6])) {
                "Issuer must be a CRL-signing CA"
            }
            val now = clock.instant().truncatedTo(ChronoUnit.SECONDS)
            val next = now.plus(validDays.toLong(), ChronoUnit.DAYS)
            require(!now.isBefore(ca.notBefore.toInstant()) && !next.isAfter(ca.notAfter.toInstant())) {
                "CRL validity must be within issuer validity"
            }
            connection.prepareStatement("INSERT INTO ca_issuer_serial (issuer_name, next_serial) VALUES (?, 1) ON CONFLICT DO NOTHING").use {
                it.setString(1, issuer)
                it.executeUpdate()
            }
            touchIssuer(issuer)
            val number = connection.prepareStatement("SELECT next_crl_number FROM ca_issuer_serial WHERE issuer_name = ?").use {
                it.setString(1, issuer)
                it.executeQuery().use { rows -> check(rows.next()); rows.getLong(1) }
            }
            check(number > 0 && number < Long.MAX_VALUE) { "CRL number range is exhausted" }
            connection.prepareStatement(
                "SELECT COUNT(*) FROM (SELECT ca_fingerprint FROM ca_issuance WHERE issuer_name = ? " +
                    "UNION ALL SELECT ca_fingerprint FROM ca_crl WHERE issuer_name = ?) WHERE ca_fingerprint <> ?"
            ).use {
                it.setString(1, issuer)
                it.setString(2, issuer)
                it.setString(3, fingerprint)
                it.executeQuery().use { rows -> check(rows.next()); require(rows.getLong(1) == 0L) { "Issuer name is shared by different CA certificates" } }
            }
            val revoked = connection.prepareStatement(
                "SELECT operation_id, issuer_name, serial_number, request_fingerprint, ca_fingerprint, certificate_der, issued_at, revoked_at, revocation_reason " +
                    "FROM ca_issuance WHERE issuer_name = ? AND revoked_at IS NOT NULL ORDER BY serial_number LIMIT ?"
            ).use {
                it.setString(1, issuer)
                it.setInt(2, MAX_CRL_ENTRIES + 1)
                it.executeQuery().use { rows -> buildList { while (rows.next()) add(record(rows)) } }
            }
            require(revoked.size <= MAX_CRL_ENTRIES) { "Too many revoked certificates for one CRL" }
            require(revoked.all { !checkNotNull(it.revocation).time.isAfter(now) }) { "Revocation time is later than CRL issuance" }
            checkCancelled(cancellation)
            val encoded = create(number, now, next, revoked).copyOf()
            require(encoded.isNotEmpty() && encoded.size <= MAX_CRL_BYTES) { "Invalid CRL size" }
            val input = ByteArrayInputStream(encoded)
            val crl = CertificateFactory.getInstance("X.509").generateCRL(input) as? X509CRL
                ?: throw IllegalArgumentException("Invalid CRL")
            require(input.available() == 0 && crl.encoded.contentEquals(encoded)) { "CRL must be canonical DER" }
            require(crl.issuerX500Principal == ca.subjectX500Principal &&
                crl.thisUpdate.toInstant() == now && crl.nextUpdate?.toInstant() == next) { "Unexpected CRL issuer or validity" }
            val extension = crl.getExtensionValue("2.5.29.20")
            val crlNumber = extension?.let { ASN1Integer.getInstance(ASN1Primitive.fromByteArray(ASN1OctetString.getInstance(it).octets)).value }
            require(crlNumber == BigInteger.valueOf(number)) { "Unexpected CRL number" }
            crl.verify(ca.publicKey)
            val entries = crl.revokedCertificates.orEmpty()
            require(entries.size == revoked.size && revoked.all { entry ->
                val actual = crl.getRevokedCertificate(BigInteger.valueOf(entry.serial))
                val marker = checkNotNull(entry.revocation)
                actual != null && actual.revocationDate.toInstant() == marker.time &&
                    (actual.revocationReason?.ordinal ?: 0) == marker.reason.code
            }) { "CRL entries do not match the recorded revocations" }
            checkCancelled(cancellation)
            connection.prepareStatement(
                "INSERT INTO ca_crl (operation_id, issuer_name, ca_fingerprint, crl_number, valid_days, crl_der) VALUES (?, ?, ?, ?, ?, ?)"
            ).use {
                it.setString(1, operationId.toString())
                it.setString(2, issuer)
                it.setString(3, fingerprint)
                it.setLong(4, number)
                it.setInt(5, validDays)
                it.setBytes(6, encoded)
                it.executeUpdate()
            }
            connection.prepareStatement("UPDATE ca_issuer_serial SET next_crl_number = ? WHERE issuer_name = ?").use {
                it.setLong(1, number + 1)
                it.setString(2, issuer)
                check(it.executeUpdate() == 1)
            }
            checkCancelled(cancellation)
            CaCrlRecord(operationId, issuer, fingerprint, number, validDays, encoded.copyOf())
        }
    }

    fun findCrl(operationId: UUID): CaCrlRecord? = access {
        ensureSchema()
        findCrlInternal(operationId)
    }

    private fun findCrlInternal(operationId: UUID): CaCrlRecord? =
        connection.prepareStatement("SELECT issuer_name, ca_fingerprint, crl_number, valid_days, crl_der FROM ca_crl WHERE operation_id = ?").use {
            it.setString(1, operationId.toString())
            it.executeQuery().use { rows ->
                if (!rows.next()) null else CaCrlRecord(operationId, rows.getString(1), rows.getString(2), rows.getLong(3), rows.getInt(4), rows.getBytes(5))
            }
        }

    private fun touchIssuer(issuer: String) {
        connection.prepareStatement("UPDATE ca_issuer_serial SET revision = revision + 1 WHERE issuer_name = ?").use {
            it.setString(1, issuer)
            check(it.executeUpdate() == 1) { "CA issuer state is unavailable" }
        }
    }

    private fun findInternal(operationId: UUID): CaIssuanceRecord? =
        connection.prepareStatement(
            "SELECT operation_id, issuer_name, serial_number, request_fingerprint, ca_fingerprint, certificate_der, issued_at, revoked_at, revocation_reason " +
                "FROM ca_issuance WHERE operation_id = ?"
        ).use {
            it.setString(1, operationId.toString())
            it.executeQuery().use { rows -> if (rows.next()) record(rows) else null }
        }

    private fun record(rows: java.sql.ResultSet): CaIssuanceRecord {
        val time = rows.getString(8)
        val code = rows.getInt(9).let { if (rows.wasNull()) null else it }
        check((time == null) == (code == null)) { "Incomplete CA revocation record" }
        val revocation = if (time == null || code == null) null else {
            val reason = checkNotNull(CaRevocationReason.entries.find { it.code == code }) { "Invalid CA revocation reason" }
            CaRevocation(Instant.parse(time), reason)
        }
        return CaIssuanceRecord(
            UUID.fromString(rows.getString(1)), rows.getString(2), rows.getLong(3), rows.getString(4),
            rows.getString(5), rows.getBytes(6), Instant.parse(rows.getString(7)), revocation
        )
    }

    private fun ensureSchema() {
        if (ready) return
        transaction {
            connection.createStatement().use {
                it.execute("CREATE TABLE IF NOT EXISTS ca_issuer_serial (issuer_name VARCHAR PRIMARY KEY, next_serial BIGINT NOT NULL)")
                it.execute(
                    "CREATE TABLE IF NOT EXISTS ca_issuance (operation_id VARCHAR PRIMARY KEY, issuer_name VARCHAR NOT NULL, " +
                        "serial_number BIGINT NOT NULL, request_fingerprint VARCHAR NOT NULL, ca_fingerprint VARCHAR NOT NULL, certificate_der BLOB NOT NULL, " +
                        "issued_at VARCHAR NOT NULL, UNIQUE (issuer_name, serial_number))"
                )
                it.execute("ALTER TABLE ca_issuance ADD COLUMN IF NOT EXISTS revoked_at VARCHAR")
                it.execute("ALTER TABLE ca_issuance ADD COLUMN IF NOT EXISTS revocation_reason INTEGER")
                it.execute("ALTER TABLE ca_issuer_serial ADD COLUMN IF NOT EXISTS revision BIGINT DEFAULT 0")
                it.execute("ALTER TABLE ca_issuer_serial ADD COLUMN IF NOT EXISTS next_crl_number BIGINT DEFAULT 1")
                it.execute(
                    "CREATE TABLE IF NOT EXISTS ca_crl (operation_id VARCHAR PRIMARY KEY, issuer_name VARCHAR NOT NULL, " +
                        "ca_fingerprint VARCHAR NOT NULL, crl_number BIGINT NOT NULL, valid_days INTEGER NOT NULL, crl_der BLOB NOT NULL, " +
                        "UNIQUE (issuer_name, crl_number))"
                )
            }
        }
        ready = true
    }

    private fun <T> access(block: () -> T): T {
        lock.lockInterruptibly()
        try {
            check(!closing.get()) { "CA ledger is closing" }
            return block()
        } finally {
            lock.unlock()
        }
    }

    override fun close() {
        if (!closing.compareAndSet(false, true)) return
        if (lock.tryLock()) {
            try {
                connection.close()
            } finally {
                lock.unlock()
            }
        } else {
            Thread({
                lock.withLock {
                    try {
                        connection.close()
                    } catch (failure: SQLException) {
                        AppLogger.warn("component=ca-ledger stage=close error=${failure.javaClass.name}")
                    }
                }
            }, "ca-ledger-close").apply { isDaemon = true }.start()
        }
    }

    private fun <T> transaction(block: () -> T): T {
        check(connection.autoCommit) { "CA ledger requires a dedicated connection outside a transaction" }
        connection.autoCommit = false
        var ended = false
        var failure: Throwable? = null
        try {
            val result = block()
            connection.commit()
            ended = true
            return result
        } catch (error: Throwable) {
            failure = error
            try {
                connection.rollback()
                ended = true
            } catch (rollback: Throwable) {
                error.addSuppressed(rollback)
                try {
                    connection.close()
                } catch (close: Throwable) {
                    error.addSuppressed(close)
                }
            }
            throw error
        } finally {
            if (ended) {
                try {
                    connection.autoCommit = true
                } catch (reset: Throwable) {
                    if (failure == null) throw reset else failure.addSuppressed(reset)
                }
            }
        }
    }

    private fun checkCancelled(cancellation: CancellationToken) {
        if (cancellation.cancelled) throw CancellationException("CA issuance cancelled")
    }

    private fun caFingerprint(ca: X509Certificate): String =
        MessageDigest.getInstance("SHA-256").digest(ca.encoded).joinToString("") { "%02x".format(it) }

    private companion object {
        val FINGERPRINT = Regex("[0-9a-f]{64}")
        const val MAX_CERTIFICATE_BYTES = 1024 * 1024
        const val MAX_PAGE_SIZE = 1000
        const val MAX_CRL_ENTRIES = 100_000
        const val MAX_CRL_BYTES = 16 * 1024 * 1024
    }
}
