package com.sk.devutils.persist

import com.sk.cryptoutils.crypto.spi.CancellationToken
import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.sql.SQLException
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Date
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.security.auth.x500.X500Principal
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.X509v2CRLBuilder
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.duckdb.DuckDBConnection

class CaIssuanceLedgerTest {
    private val keys: KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
    private val name = X500Principal("CN=Ledger test CA")
    private val ca = certificate(BigInteger.ONE, name, true)
    private val fingerprint = "a".repeat(64)

    @Test
    fun `committed issuance survives reopening and retries return the same certificate`() {
        val location = StoreTestDatabase.newLocation()
        val operation = UUID.randomUUID()
        val first = StoreTestDatabase.open(location).use { connection ->
            val ledger = CaIssuanceLedger(connection)
            val issued = ledger.issue(ca, operation, fingerprint, CancellationToken.NEVER) { certificate(it).encoded }
            assertEquals(1L, issued.serial)
            assertFailsWith<IllegalArgumentException> {
                ledger.issue(ca, operation, "b".repeat(64), CancellationToken.NEVER) { error("must not sign") }
            }
            val otherCa = certificate(BigInteger.TEN, name, true)
            assertFailsWith<IllegalArgumentException> {
                ledger.issue(otherCa, operation, fingerprint, CancellationToken.NEVER) { error("must not sign") }
            }
            issued
        }
        StoreTestDatabase.open(location).use { connection ->
            val ledger = CaIssuanceLedger(connection)
            val retried = ledger.issue(ca, operation, fingerprint, CancellationToken.NEVER) { error("must not sign") }
            assertContentEquals(first.certificate, retried.certificate)
            assertContentEquals(first.certificate, assertNotNull(ledger.find(operation)).certificate)
            assertEquals(2L, ledger.issue(ca, UUID.randomUUID(), fingerprint, CancellationToken.NEVER) { certificate(it).encoded }.serial)
            assertEquals(listOf(2L), ledger.list(name, afterSerial = 1, limit = 1).map { it.serial })
            assertFailsWith<IllegalArgumentException> { ledger.list(name, limit = 1001) }
        }
    }

    @Test
    fun `failed or cancelled issuance does not consume serial or leave a record`() {
        StoreTestDatabase.open(StoreTestDatabase.newLocation()).use { connection ->
            val ledger = CaIssuanceLedger(connection)
            val invalid = UUID.randomUUID()
            assertFailsWith<IllegalArgumentException> {
                ledger.issue(ca, invalid, fingerprint, CancellationToken.NEVER) { certificate(BigInteger.TEN).encoded }
            }
            assertNull(ledger.find(invalid))
            val otherKeys = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
            assertFailsWith<java.security.SignatureException> {
                ledger.issue(ca, invalid, fingerprint, CancellationToken.NEVER) { certificate(it, signingKeys = otherKeys).encoded }
            }
            assertNull(ledger.find(invalid))
            val cancelled = AtomicBoolean(false)
            val token = object : CancellationToken { override val cancelled get() = cancelled.get() }
            val operation = UUID.randomUUID()
            assertFailsWith<java.util.concurrent.CancellationException> {
                ledger.issue(ca, operation, fingerprint, token) {
                    certificate(it).encoded.also { cancelled.set(true) }
                }
            }
            assertNull(ledger.find(operation))
            assertEquals(1L, ledger.issue(ca, operation, fingerprint, CancellationToken.NEVER) { certificate(it).encoded }.serial)
        }
    }

    @Test
    fun `exhausted serial range fails before signing`() {
        StoreTestDatabase.open(StoreTestDatabase.newLocation()).use { connection ->
            val ledger = CaIssuanceLedger(connection)
            ledger.issue(ca, UUID.randomUUID(), fingerprint, CancellationToken.NEVER) { certificate(it).encoded }
            connection.createStatement().use { it.executeUpdate("UPDATE ca_issuer_serial SET next_serial = ${Long.MAX_VALUE}") }
            val operation = UUID.randomUUID()
            assertFailsWith<IllegalStateException> {
                ledger.issue(ca, operation, fingerprint, CancellationToken.NEVER) { error("must not sign") }
            }
            assertNull(ledger.find(operation))
        }
    }

    @Test
    fun `revocation is durable idempotent and bound to the issuing CA`() {
        val location = StoreTestDatabase.newLocation()
        val operation = UUID.randomUUID()
        val time = Instant.parse("2025-01-01T00:00:00Z")
        val clock = Clock.fixed(time, ZoneOffset.UTC)
        StoreTestDatabase.open(location).use { connection ->
            val ledger = CaIssuanceLedger(connection, clock)
            assertNull(ledger.issue(ca, operation, fingerprint, CancellationToken.NEVER) { certificate(it).encoded }.revocation)
            val otherCa = certificate(BigInteger.TEN, name, true)
            assertFailsWith<IllegalArgumentException> {
                ledger.revoke(otherCa, operation, CaRevocationReason.KEY_COMPROMISE, CancellationToken.NEVER)
            }
            val cancelled = object : CancellationToken { override val cancelled = true }
            assertFailsWith<java.util.concurrent.CancellationException> {
                ledger.revoke(ca, operation, CaRevocationReason.KEY_COMPROMISE, cancelled)
            }
            assertNull(ledger.find(operation)!!.revocation)
            val revoked = ledger.revoke(ca, operation, CaRevocationReason.KEY_COMPROMISE, CancellationToken.NEVER)
            assertEquals(CaRevocation(time, CaRevocationReason.KEY_COMPROMISE), revoked.revocation)
            assertEquals(revoked.revocation, ledger.revoke(ca, operation, CaRevocationReason.KEY_COMPROMISE, CancellationToken.NEVER).revocation)
            assertFailsWith<IllegalArgumentException> {
                ledger.revoke(ca, operation, CaRevocationReason.SUPERSEDED, CancellationToken.NEVER)
            }
        }
        StoreTestDatabase.open(location).use { connection ->
            val ledger = CaIssuanceLedger(connection, clock)
            assertEquals(CaRevocation(time, CaRevocationReason.KEY_COMPROMISE), ledger.find(operation)!!.revocation)
            assertEquals(CaRevocation(time, CaRevocationReason.KEY_COMPROMISE), ledger.list(name).single().revocation)
        }
    }

    @Test
    fun `signed CRL snapshots are numbered recoverable and match local revocations`() {
        val location = StoreTestDatabase.newLocation()
        val clock = Clock.fixed(Instant.parse("2025-01-01T00:00:00Z"), ZoneOffset.UTC)
        val issueId = UUID.randomUUID()
        val crlId = UUID.randomUUID()
        val first = StoreTestDatabase.open(location).use { connection ->
            val ledger = CaIssuanceLedger(connection, clock)
            ledger.issue(ca, issueId, fingerprint, CancellationToken.NEVER) { certificate(it).encoded }
            ledger.revoke(ca, issueId, CaRevocationReason.KEY_COMPROMISE, CancellationToken.NEVER)
            val record = ledger.createCrl(ca, crlId, 1, CancellationToken.NEVER, ::crl)
            assertEquals(1L, record.number)
            assertContentEquals(record.encoded, ledger.createCrl(ca, crlId, 1, CancellationToken.NEVER) { _, _, _, _ ->
                error("retry must not sign")
            }.encoded)
            assertFailsWith<IllegalArgumentException> {
                ledger.createCrl(ca, UUID.randomUUID(), 1, CancellationToken.NEVER) { number, now, next, _ ->
                    crl(number, now, next, emptyList())
                }
            }
            assertEquals(2L, ledger.createCrl(ca, UUID.randomUUID(), 1, CancellationToken.NEVER, ::crl).number)
            record
        }
        StoreTestDatabase.open(location).use { connection ->
            val ledger = CaIssuanceLedger(connection, clock)
            assertContentEquals(first.encoded, assertNotNull(ledger.findCrl(crlId)).encoded)
            assertEquals(3L, ledger.createCrl(ca, UUID.randomUUID(), 1, CancellationToken.NEVER, ::crl).number)
        }
    }

    @Test
    fun `CRL snapshots reject a different CA certificate sharing the issuer name`() {
        val clock = Clock.fixed(Instant.parse("2025-01-01T00:00:00Z"), ZoneOffset.UTC)
        StoreTestDatabase.open(StoreTestDatabase.newLocation()).use { connection ->
            val ledger = CaIssuanceLedger(connection, clock)
            ledger.issue(ca, UUID.randomUUID(), fingerprint, CancellationToken.NEVER) { certificate(it).encoded }
            val other = certificate(BigInteger.TEN, name, true)
            ledger.issue(other, UUID.randomUUID(), fingerprint, CancellationToken.NEVER) { certificate(it).encoded }
            assertFailsWith<IllegalArgumentException> {
                ledger.createCrl(ca, UUID.randomUUID(), 1, CancellationToken.NEVER, ::crl)
            }
            StoreTestDatabase.open(StoreTestDatabase.newLocation()).use { connection ->
                val ledger = CaIssuanceLedger(connection, clock)
                ledger.createCrl(ca, UUID.randomUUID(), 1, CancellationToken.NEVER, ::crl)
                val other = certificate(BigInteger.TEN, name, true)
                assertFailsWith<IllegalArgumentException> {
                    ledger.createCrl(other, UUID.randomUUID(), 1, CancellationToken.NEVER, ::crl)
                }
            }
        }
    }

    @Test
    fun `CRL snapshot and concurrent revocation cannot both commit from the same state`() {
        val location = StoreTestDatabase.newLocation()
        val clock = Clock.fixed(Instant.parse("2025-01-01T00:00:00Z"), ZoneOffset.UTC)
        StoreTestDatabase.open(location).use { firstConnection ->
            firstConnection.unwrap(DuckDBConnection::class.java).duplicate().use { secondConnection ->
                val first = CaIssuanceLedger(firstConnection, clock)
                val second = CaIssuanceLedger(secondConnection, clock)
                val issueId = UUID.randomUUID()
                first.issue(ca, issueId, fingerprint, CancellationToken.NEVER) { certificate(it).encoded }
                second.list(name)
                val signing = CountDownLatch(1)
                val release = CountDownLatch(1)
                val pool = Executors.newSingleThreadExecutor()
                try {
                    val future = pool.submit<CaCrlRecord> {
                        first.createCrl(ca, UUID.randomUUID(), 1, CancellationToken.NEVER) { number, now, next, entries ->
                            signing.countDown()
                            assertTrue(release.await(20, TimeUnit.SECONDS))
                            crl(number, now, next, entries)
                        }
                    }
                    assertTrue(signing.await(20, TimeUnit.SECONDS))
                    assertFailsWith<SQLException> {
                        second.revoke(ca, issueId, CaRevocationReason.KEY_COMPROMISE, CancellationToken.NEVER)
                    }
                    release.countDown()
                    assertEquals(1L, future.get(30, TimeUnit.SECONDS).number)
                    second.revoke(ca, issueId, CaRevocationReason.KEY_COMPROMISE, CancellationToken.NEVER)
                    val updated = second.createCrl(ca, UUID.randomUUID(), 1, CancellationToken.NEVER, ::crl)
                    assertEquals(2L, updated.number)
                    val parsed = CertificateFactory.getInstance("X.509").generateCRL(ByteArrayInputStream(updated.encoded))
                        as java.security.cert.X509CRL
                    assertEquals(1, parsed.revokedCertificates.size)
                } finally {
                    release.countDown()
                    pool.shutdownNow()
                    assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS))
                }
            }
        }
    }

    @Test
    fun `legacy issuance ledger gains revocation fields without losing records`() {
        val location = StoreTestDatabase.newLocation()
        val operation = UUID.randomUUID()
        StoreTestDatabase.open(location).use { connection ->
            val ledger = CaIssuanceLedger(connection)
            ledger.issue(ca, operation, fingerprint, CancellationToken.NEVER) { certificate(it).encoded }
            connection.createStatement().use {
                it.execute("ALTER TABLE ca_issuance DROP COLUMN revoked_at")
                it.execute("ALTER TABLE ca_issuance DROP COLUMN revocation_reason")
            }
        }
        StoreTestDatabase.open(location).use { connection ->
            val ledger = CaIssuanceLedger(connection)
            assertEquals(1L, ledger.find(operation)!!.serial)
            assertNull(ledger.find(operation)!!.revocation)
            assertNotNull(ledger.revoke(ca, operation, CaRevocationReason.UNSPECIFIED, CancellationToken.NEVER).revocation)
        }
    }

    @Test
    fun `shutdown defers connection close until cancelled issuance rolls back`() {
        StoreTestDatabase.open(StoreTestDatabase.newLocation()).use { connection ->
            val ledger = CaIssuanceLedger(connection)
            val started = CountDownLatch(1)
            val release = CountDownLatch(1)
            val cancelled = AtomicBoolean(false)
            val token = object : CancellationToken { override val cancelled get() = cancelled.get() }
            val executor = Executors.newFixedThreadPool(2)
            try {
                val issue = executor.submit<CaIssuanceRecord> {
                    ledger.issue(ca, UUID.randomUUID(), fingerprint, token) {
                        started.countDown()
                        check(release.await(20, TimeUnit.SECONDS))
                        certificate(it).encoded
                    }
                }
                assertTrue(started.await(20, TimeUnit.SECONDS))
                cancelled.set(true)
                executor.submit { ledger.close() }.get(5, TimeUnit.SECONDS)
                assertFalse(connection.isClosed)
                release.countDown()
                assertTrue(assertFailsWith<ExecutionException> { issue.get(20, TimeUnit.SECONDS) }.cause is java.util.concurrent.CancellationException)
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
                while (!connection.isClosed && System.nanoTime() < deadline) Thread.sleep(10)
                assertTrue(connection.isClosed)
                assertFailsWith<IllegalStateException> { ledger.find(UUID.randomUUID()) }
            } finally {
                release.countDown()
                executor.shutdownNow()
                assertTrue(executor.awaitTermination(30, TimeUnit.SECONDS))
            }
        }
    }

    @Test
    fun `concurrent transactions cannot commit the same issuer serial`() {
        val location = StoreTestDatabase.newLocation()
        StoreTestDatabase.open(location).use { firstConnection ->
            firstConnection.unwrap(DuckDBConnection::class.java).duplicate().use { secondConnection ->
                val first = CaIssuanceLedger(firstConnection)
                val second = CaIssuanceLedger(secondConnection)
                first.issue(ca, UUID.randomUUID(), fingerprint, CancellationToken.NEVER) { certificate(it).encoded }
                second.list(name)
                val barrier = CyclicBarrier(2)
                val executor = Executors.newFixedThreadPool(2)
                val operations = listOf(UUID.randomUUID(), UUID.randomUUID())
                try {
                    val futures = listOf(first, second).mapIndexed { index, ledger ->
                        executor.submit<CaIssuanceRecord> {
                            ledger.issue(ca, operations[index], fingerprint, CancellationToken.NEVER) {
                                barrier.await(20, TimeUnit.SECONDS)
                                certificate(it).encoded
                            }
                        }
                    }
                    val results = futures.map { future ->
                        try {
                            future.get(30, TimeUnit.SECONDS)
                        } catch (failure: ExecutionException) {
                            assertTrue(failure.cause is SQLException)
                            null
                        }
                    }
                    assertEquals(1, results.count { it != null })
                    val missing = results.indexOf(null)
                    val recovered = listOf(first, second)[missing].issue(ca, operations[missing], fingerprint, CancellationToken.NEVER) {
                        certificate(it).encoded
                    }
                    assertEquals(3L, recovered.serial)
                    assertEquals(listOf(1L, 2L, 3L), first.list(name).map { it.serial })
                } finally {
                    executor.shutdownNow()
                    assertTrue(executor.awaitTermination(30, TimeUnit.SECONDS))
                }
            }
        }
    }

    private fun crl(number: Long, now: Instant, next: Instant, entries: List<CaIssuanceRecord>): ByteArray {
        val builder = X509v2CRLBuilder(X500Name.getInstance(name.encoded), Date.from(now))
        builder.setNextUpdate(Date.from(next))
        builder.addExtension(Extension.cRLNumber, false, ASN1Integer(number))
        entries.forEach {
            val revocation = checkNotNull(it.revocation)
            builder.addCRLEntry(BigInteger.valueOf(it.serial), Date.from(revocation.time), revocation.reason.code)
        }
        return builder.build(JcaContentSignerBuilder("SHA256withECDSA").build(keys.private)).encoded
    }

    private fun certificate(
        serial: BigInteger,
        subject: X500Principal = X500Principal("CN=Issued"),
        isCa: Boolean = false,
        signingKeys: KeyPair = keys
    ): X509Certificate {
        val now = Instant.parse("2025-01-01T00:00:00Z")
        val builder = JcaX509v3CertificateBuilder(
            name, serial, Date.from(now), Date.from(now.plusSeconds(86400)), subject, keys.public
        )
        if (isCa) builder.addExtension(Extension.basicConstraints, true, BasicConstraints(true))
        val der = builder.build(JcaContentSignerBuilder("SHA256withECDSA").build(signingKeys.private)).encoded
        return CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der)) as X509Certificate
    }
}
