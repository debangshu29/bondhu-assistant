package com.bondhu.assistant

import com.bondhu.assistant.core.HealthIssueType
import com.bondhu.assistant.core.ServiceHealthChecker
import com.bondhu.assistant.security.BackupManager
import com.bondhu.assistant.voice.WavUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import javax.crypto.AEADBadTagException

class CoreHardeningV41Test {

    @Test
    fun backupManager_roundTripAndWrongPassphraseRejection() {
        val sample = """{"version":1,"prefs":{"language":"bn_en"},"vaultEntries":[{"placeholderKey":"ADDRESS_1","secretValue":"12 Park Street"}]}"""
        val encrypted = BackupManager.encryptBackup(sample, "Bondhu@1234")
        assertFalse(encrypted.contains("12 Park Street"))
        assertTrue(encrypted.contains("PBKDF2WithHmacSHA256"))

        val decrypted = BackupManager.decryptBackup(encrypted, "Bondhu@1234")
        assertEquals(sample, decrypted)

        // Wrong passphrase MUST fail cryptographically (GCM auth tag mismatch!)
        try {
            BackupManager.decryptBackup(encrypted, "WrongPass99")
            fail("Expected AEADBadTagException for wrong passphrase")
        } catch (_: AEADBadTagException) {
            // expected
        }

        // Non-Bondhu JSON MUST be rejected cleanly
        try {
            BackupManager.decryptBackup("""{"app":"other","data":"abc"}""", "Bondhu@1234")
            fail("Expected IllegalArgumentException for non-Bondhu file")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun serviceHealthChecker_detectsSamsungSilentKillsAndBatteryRestriction() {
        val killed = ServiceHealthChecker.evaluate(
            accessibilityEnabled = true,
            accessibilityAlive = false,
            notifListenerEnabled = true,
            notifListenerAlive = false,
            batteryUnrestricted = false,
            manufacturer = "samsung"
        )
        assertTrue(killed.hasCriticalKill)
        assertTrue(killed.isSamsungDevice)
        assertTrue(HealthIssueType.ACCESSIBILITY_KILLED_BY_OS in killed.issues)
        assertTrue(HealthIssueType.NOTIF_LISTENER_KILLED_BY_OS in killed.issues)
        assertTrue(HealthIssueType.BATTERY_RESTRICTED in killed.issues)

        val healthy = ServiceHealthChecker.evaluate(
            accessibilityEnabled = true,
            accessibilityAlive = true,
            notifListenerEnabled = true,
            notifListenerAlive = true,
            batteryUnrestricted = true,
            manufacturer = "samsung"
        )
        assertFalse(healthy.hasCriticalKill)
        assertTrue(healthy.issues.isEmpty())
    }

    @Test
    fun whisperBengaliCleanup_fixesObservedRealPhoneMishearings() {
        assertEquals(
            "১০০ টাকার মধ্যে চিকেন শাওয়ার্মা অ্যাড করে দিন",
            WavUtils.normalizeBengaliTranscript("এক শ্রাকার মদ্দে চিকন শোয়ারমা আট করে দিন")
        )
        assertEquals(
            "Ownly অ্যাপ খোলো, কম দামের মধ্যে ভালো যেটা",
            WavUtils.normalizeBengaliTranscript("অন্লি এপ খোলো, কম দাউমের মত্তে বালো যেটা")
        )
        assertEquals(
            "কিছু চাই না, রেখে দিন",
            WavUtils.normalizeBengaliTranscript("কিজুকত জাইনা, রেকেদিন")
        )
        assertEquals(
            "আটার দাম কত",
            WavUtils.normalizeBengaliTranscript("আর্তেলের দাম কত")
        )
        // Must leave normal English untouched!
        assertEquals("open youtube and play music", WavUtils.normalizeBengaliTranscript("open youtube and play music"))
    }
}
