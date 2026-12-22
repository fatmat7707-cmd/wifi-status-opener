package com.tamkeen.wifistatus

import org.junit.Assert.*
import org.junit.Test
import java.security.MessageDigest

class NetworkIdentityMatcherTest {
    private val page = "<html>stable captive portal page</html>"
    private fun hash(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun system(id: Long, host: String? = "login.example.net", gateway: String? = "10.0.0.1",
        mac: String? = null, publicIp: String? = null, fingerprint: String? = hash(page)) =
        NetworkIdentityMatcher.SystemFingerprint(id, "System $id", host, gateway, mac, publicIp, fingerprint)

    @Test fun portalAndStablePageFingerprintStronglyMatchAcrossDifferentAccessPoints() {
        val result = NetworkIdentityMatcher.findBest(
            listOf(system(1, gateway = "10.0.0.99")),
            NetworkIdentityMatcher.Evidence("https://www.login.example.net/auth", "10.0.0.1",
                pageFingerprint = page)
        )
        assertEquals(NetworkIdentityMatcher.Confidence.STRONG, result?.confidence)
        assertEquals(1L, result?.system?.id)
    }

    @Test fun portalAndGatewayOnlyRemainPossibleNotAutomatic() {
        val result = NetworkIdentityMatcher.findBest(
            listOf(system(1, fingerprint = null)),
            NetworkIdentityMatcher.Evidence("login.example.net", "10.0.0.1")
        )
        assertEquals(NetworkIdentityMatcher.Confidence.POSSIBLE, result?.confidence)
    }

    @Test fun oneSharedPortalHostIsNotEnoughToUseCard() {
        val result = NetworkIdentityMatcher.findBest(
            listOf(system(1, gateway = null, fingerprint = null)),
            NetworkIdentityMatcher.Evidence(portalHost = "login.example.net")
        )
        assertEquals(NetworkIdentityMatcher.Confidence.WEAK, result?.confidence)
    }

    @Test fun samePublicIpAloneIsNotEnough() {
        val result = NetworkIdentityMatcher.findBest(
            listOf(system(1, host = null, gateway = null, publicIp = "203.0.113.8", fingerprint = null)),
            NetworkIdentityMatcher.Evidence(publicIp = "203.0.113.8")
        )
        assertEquals(NetworkIdentityMatcher.Confidence.WEAK, result?.confidence)
    }

    @Test fun tieBetweenSystemsIsNeverStrong() {
        val result = NetworkIdentityMatcher.findBest(
            listOf(system(1), system(2)),
            NetworkIdentityMatcher.Evidence("login.example.net", "10.0.0.1", pageFingerprint = page)
        )
        assertEquals(NetworkIdentityMatcher.Confidence.POSSIBLE, result?.confidence)
    }

    @Test fun mismatchedGatewayAndPageFingerprintDoNotProduceStrongMatch() {
        val result = NetworkIdentityMatcher.findBest(
            listOf(system(1, fingerprint = "different page")),
            NetworkIdentityMatcher.Evidence("login.example.net", "10.0.0.99", pageFingerprint = page)
        )
        assertNotEquals(NetworkIdentityMatcher.Confidence.STRONG, result?.confidence)
    }
}
