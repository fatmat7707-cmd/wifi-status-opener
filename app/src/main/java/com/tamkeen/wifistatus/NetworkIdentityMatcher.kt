package com.tamkeen.wifistatus

import java.security.MessageDigest

/** Conservative matcher: SSID/BSSID identify access points, not an upstream ISP system. */
object NetworkIdentityMatcher {
    data class SystemFingerprint(
        val id: Long, val name: String, val portalHost: String?,
        val gatewayIp: String?, val gatewayMac: String?, val publicIp: String?,
        val fingerprintHash: String? = null
    )
    data class Evidence(val portalHost: String? = null, val gatewayIp: String? = null,
        val gatewayMac: String? = null, val publicIp: String? = null,
        val pageFingerprint: String? = null)
    data class Match(val system: SystemFingerprint, val score: Int,
        val confidence: Confidence, val matchedSignals: Int)
    enum class Confidence { STRONG, POSSIBLE, WEAK }

    fun findBest(systems: List<SystemFingerprint>, evidence: Evidence): Match? {
        val matches = systems.mapNotNull { system ->
            var score = 0
            var signals = 0
            if (sameHost(system.portalHost, evidence.portalHost)) { score += 35; signals++ }
            if (same(system.gatewayIp, evidence.gatewayIp)) { score += 20; signals++ }
            if (sameMac(system.gatewayMac, evidence.gatewayMac)) { score += 30; signals++ }
            if (same(system.publicIp, evidence.publicIp)) { score += 10; signals++ }
            if (sameHash(system.fingerprintHash, evidence.pageFingerprint)) { score += 40; signals++ }
            if (signals == 0) null else Match(system, score.coerceAtMost(100), when {
                score >= 75 && signals >= 2 -> Confidence.STRONG
                score >= 35 && signals >= 2 -> Confidence.POSSIBLE
                else -> Confidence.WEAK
            }, signals)
        }.sortedByDescending { it.score }
        val best = matches.firstOrNull() ?: return null
        val second = matches.getOrNull(1)
        // A close score is ambiguous. Never auto-associate a system on a tie or near-tie.
        return if (second != null && best.score - second.score < 10)
            best.copy(confidence = Confidence.POSSIBLE) else best
    }

    private fun same(a: String?, b: String?) =
        !a.isNullOrBlank() && !b.isNullOrBlank() && a.trim() == b.trim()
    private fun sameMac(a: String?, b: String?) =
        !a.isNullOrBlank() && !b.isNullOrBlank() &&
            a.replace("-", ":").lowercase() == b.replace("-", ":").lowercase()
    private fun sameHash(storedHash: String?, rawFingerprint: String?): Boolean {
        if (storedHash.isNullOrBlank() || rawFingerprint.isNullOrBlank()) return false
        val digest = MessageDigest.getInstance("SHA-256").digest(rawFingerprint.toByteArray(Charsets.UTF_8))
        val candidate = digest.joinToString("") { "%02x".format(it) }
        return storedHash.equals(candidate, ignoreCase = true)
    }
    private fun sameHost(a: String?, b: String?): Boolean {
        if (a.isNullOrBlank() || b.isNullOrBlank()) return false
        fun normalize(v: String) = v.trim().lowercase()
            .removePrefix("https://").removePrefix("http://")
            .substringBefore('/').substringBefore(':').removePrefix("www.")
        return normalize(a) == normalize(b)
    }
}
