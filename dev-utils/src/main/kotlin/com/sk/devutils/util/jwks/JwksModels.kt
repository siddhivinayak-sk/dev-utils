package com.sk.devutils.util.jwks

import java.time.Instant

open class JwksException(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)

enum class JwksCertificateState { VALID, EXPIRED, NOT_YET_VALID }

enum class JwksSaveLayout { COMBINED, PER_KID }

data class JwksCertificate(
    val pem: String,
    val subject: String,
    val issuer: String,
    val notBefore: Instant,
    val notAfter: Instant,
    val state: JwksCertificateState,
    val x5tMatches: Boolean?,
    val x5tS256Matches: Boolean?,
    val keyMatches: Boolean
)

data class JwksKeyEntry(
    val index: Int,
    val kid: String?,
    val kty: String?,
    val alg: String?,
    val use: String?,
    val crv: String?,
    val isPrivate: Boolean,
    val thumbprint: String?,
    val publicPem: String?,
    val privatePem: String?,
    val certificate: JwksCertificate?,
    val certificateError: String?,
    val skipReason: String?,
    val findings: List<String>
) {
    val skipped: Boolean get() = skipReason != null

    val identity: String get() = kid ?: thumbprint ?: "#$index"

    val fingerprint: String
        get() = listOf(
            thumbprint.orEmpty(),
            alg.orEmpty(),
            use.orEmpty(),
            kty.orEmpty(),
            crv.orEmpty(),
            certificate?.pem.orEmpty(),
            skipReason.orEmpty()
        ).joinToString("|")
}

data class JwksConversion(val entries: List<JwksKeyEntry>)

data class JwksFilter(
    val kid: String = "",
    val kty: String = "",
    val use: String = "",
    val alg: String = ""
) {
    fun accepts(entry: JwksKeyEntry): Boolean =
        (kid.isBlank() || entry.kid.orEmpty().contains(kid.trim(), ignoreCase = true)) &&
            (kty.isBlank() || entry.kty.orEmpty().equals(kty.trim(), ignoreCase = true)) &&
            (use.isBlank() || entry.use.orEmpty().equals(use.trim(), ignoreCase = true)) &&
            (alg.isBlank() || entry.alg.orEmpty().equals(alg.trim(), ignoreCase = true))
}

enum class JwksChange { ADDED, CHANGED, REMOVED }

data class JwksDiff(val changes: Map<String, JwksChange>) {
    val added: List<String> get() = of(JwksChange.ADDED)
    val removed: List<String> get() = of(JwksChange.REMOVED)
    val changed: List<String> get() = of(JwksChange.CHANGED)

    private fun of(change: JwksChange): List<String> = changes.filterValues { it == change }.keys.toList()

    companion object {
        fun snapshotOf(entries: List<JwksKeyEntry>): Map<String, String> =
            entries.associate { it.identity to it.fingerprint }

        fun between(previous: Map<String, String>, current: Map<String, String>): JwksDiff {
            val changes = LinkedHashMap<String, JwksChange>()
            current.forEach { (id, fingerprint) ->
                val before = previous[id]
                if (before == null) {
                    changes[id] = JwksChange.ADDED
                } else if (before != fingerprint) {
                    changes[id] = JwksChange.CHANGED
                }
            }
            previous.keys.filter { it !in current }.forEach { changes[it] = JwksChange.REMOVED }
            return JwksDiff(changes)
        }
    }
}
