package com.tamkeen.wifistatus

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CardVaultDeviceTest {
    @Test fun androidKeystoreCardRoundTripAndTamperProtection() {
        val card = "TEST-CARD-2026-12345"
        val encrypted = CardVaultCrypto.encrypt(card)
        assertNotEquals(card, encrypted.cipherText)
        assertEquals(card, CardVaultCrypto.decrypt(encrypted.cipherText, encrypted.iv))
        var rejected = false
        try {
            CardVaultCrypto.decrypt(encrypted.cipherText.dropLast(2) + "AA", encrypted.iv)
        } catch (_: Exception) {
            rejected = true
        }
        assertTrue("AES-GCM must reject modified ciphertext", rejected)
    }

    @Test fun portableBackupRestoresAndReencryptsCardsOnThisDevice() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = NetworkDatabase.getInstance(context)
        val systemId = db.createNetworkSystem("Instrumented test system")
        val originalCard = "BACKUP-ROUNDTRIP-987654"
        val cardId = db.saveCard(systemId, "instrumented", originalCard)
        val passphrase = "strong-test-passphrase-2026"
        val encryptedBackup = SecureBackup.encrypt(db.exportBackupJson(), passphrase)
        val restoredJson = SecureBackup.decrypt(encryptedBackup, passphrase)
        db.restoreBackupJson(restoredJson)
        val restoredCard = db.readCard(cardId)
        assertEquals(originalCard, restoredCard)
    }


    @Test fun twoDifferentAccessPointsCanBelongToOneInternetSystem() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = NetworkDatabase.getInstance(context)
        val systemId = db.createNetworkSystem("Multi AP test")
        db.recordAccessPoint(systemId, "Site-WiFi-East", "02:00:00:00:01:01", 2412)
        db.recordAccessPoint(null, "Site-WiFi-West", "02:00:00:00:02:02", 5180)
        db.attachAccessPointToSystem("Site-WiFi-West", "02:00:00:00:02:02", systemId)
        assertEquals(systemId, db.getAccessPointSystemId("Site-WiFi-East", "02:00:00:00:01:01"))
        assertEquals(systemId, db.getAccessPointSystemId("Site-WiFi-West", "02:00:00:00:02:02"))
    }

    @Test fun wrongBackupPassphraseIsRejected() {
        val encrypted = SecureBackup.encrypt("{\"backupVersion\":1}", "correct-test-passphrase")
        var rejected = false
        try {
            SecureBackup.decrypt(encrypted, "incorrect-test-passphrase")
        } catch (_: Exception) {
            rejected = true
        }
        assertTrue("Wrong passphrase must not decrypt the backup", rejected)
    }
}
