package com.tamkeen.wifistatus

import org.junit.Assert.*
import org.junit.Test

class NetworkIdentityMatcherTest {
    private fun system(id: Long, host: String? = "login.example.net", gateway: String? = "10.0.0.1",
        mac: String? = null, publicIp: String? = null) =
        NetworkIdentityMatcher.SystemFingerprint(id, "System $id", host, gateway, mac, publicIp)

    @Test fun portalAndGatewayStronglyMatchAcrossDifferentAccessPoints() {
        val result = NetworkIdentityMatcher.findBest(
            listOf(system(1)),
            NetworkIdentityMatcher.Evidence("https://www.login.example.net/auth", "10.0.0.1")
        )
        assertEquals(NetworkIdentityMatcher.Confidence.STRONG, result?.confidence)
        assertEquals(1L, result?.system?.id)
    }

    @Test fun oneSharedPortalHostIsNotEnoughToUseCard() {
        val result = NetworkIdentityMatcher.findBest(
            listOf(system(1)),
            NetworkIdentityMatcher.Evidence(portalHost = "login.example.net")
        )
        assertEquals(NetworkIdentityMatcher.Confidence.WEAK, result?.confidence)
    }

    @Test fun samePublicIpAloneIsNotEnough() {
        val result = NetworkIdentityMatcher.findBest(
            listOf(system(1, host = null, gateway = null, publicIp = "203.0.113.8")),
            NetworkIdentityMatcher.Evidence(publicIp = "203.0.113.8")
        )
        assertEquals(NetworkIdentityMatcher.Confidence.WEAK, result?.confidence)
    }

    @Test fun tieBetweenSystemsIsNeverStrong() {
        val result = NetworkIdentityMatcher.findBest(
            listOf(system(1), system(2)),
            NetworkIdentityMatcher.Evidence("login.example.net", "10.0.0.1")
        )
        assertEquals(NetworkIdentityMatcher.Confidence.POSSIBLE, result?.confidence)
    }

    @Test fun mismatchedGatewayDoesNotProduceStrongMatch() {
        val result = NetworkIdentityMatcher.findBest(
            listOf(system(1)),
            NetworkIdentityMatcher.Evidence("login.example.net", "10.0.0.99")
        )
        assertNotEquals(NetworkIdentityMatcher.Confidence.STRONG, result?.confidence)
    }
}
