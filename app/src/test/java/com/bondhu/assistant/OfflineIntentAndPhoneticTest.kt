package com.bondhu.assistant

import com.bondhu.assistant.actions.BilingualConfirm
import com.bondhu.assistant.actions.ConfirmChoice
import com.bondhu.assistant.actions.ContactsHelper
import com.bondhu.assistant.actions.OfflineCommand
import com.bondhu.assistant.actions.OfflineIntentMatcher
import com.bondhu.assistant.actions.VaultFormFiller
import com.bondhu.assistant.model.VaultEntry
import com.bondhu.assistant.privacy.PrivacyGatekeeper
import com.bondhu.assistant.privacy.ScamLevel
import com.bondhu.assistant.privacy.ScamShield
import com.bondhu.assistant.voice.WavUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineIntentAndPhoneticTest {

    @Test
    fun matchesEnglishAndBengaliCallCommands() {
        val c1 = OfflineIntentMatcher.match("Call Maa") as OfflineCommand.CallContactByName
        assertEquals("Maa", c1.query)

        val c2 = OfflineIntentMatcher.match("কল মা") as OfflineCommand.CallContactByName
        assertTrue(ContactsHelper.matchesName("Maa", c2.query))
        assertTrue(ContactsHelper.matchesName("Mom", c2.query))

        val c3 = OfflineIntentMatcher.match("কল রাহুল") as OfflineCommand.CallContactByName
        assertTrue(ContactsHelper.matchesName("Rahul", c3.query))

        val c4 = OfflineIntentMatcher.match("অনন্যাকে কল করো") as OfflineCommand.CallContactByName
        assertTrue(ContactsHelper.matchesName("Ananya", c4.query))

        val c5 = OfflineIntentMatcher.match("Call Suresh Roy") as OfflineCommand.CallContactByName
        assertTrue(ContactsHelper.matchesName("Suresh Roy", c5.query))
    }

    @Test
    fun matchesOpenPhoneInEnglishAndBengali() {
        assertEquals(OfflineCommand.OpenPhoneApp, OfflineIntentMatcher.match("open phone"))
        assertEquals(OfflineCommand.OpenPhoneApp, OfflineIntentMatcher.match("ওপেন ফোন"))
        assertEquals(OfflineCommand.OpenPhoneApp, OfflineIntentMatcher.match("ফোন খোলো"))
    }

    @Test
    fun matchesWhatsAppMessageInEnglishAndBengali() {
        val m1 = OfflineIntentMatcher.match("message Priya hello how are you") as OfflineCommand.WhatsAppSend
        assertTrue(ContactsHelper.matchesName("Priya", m1.query))
        assertEquals("hello how are you", m1.message)

        val m2 = OfflineIntentMatcher.match("মেসেজ রাহুল হ্যালো") as OfflineCommand.WhatsAppSend
        assertTrue(ContactsHelper.matchesName("Rahul", m2.query))
        assertEquals("hello", m2.message)

        val m3 = OfflineIntentMatcher.match("দাদাকে মেসেজ করো হ্যালো") as OfflineCommand.WhatsAppSend
        assertTrue(ContactsHelper.matchesName("Dada", m3.query))
        assertEquals("hello", m3.message)
    }

    @Test
    fun matchesYouTubePlayInEnglishAndBengali() {
        val y1 = OfflineIntentMatcher.match("open youtube and play music") as OfflineCommand.PlayYouTube
        assertEquals("music", y1.query)

        val y2 = OfflineIntentMatcher.match("ওপেন ইউটিউব অ্যান্ড প্লে মিউজিক") as OfflineCommand.PlayYouTube
        assertEquals("music", y2.query)

        val y3 = OfflineIntentMatcher.match("play Rabindra sangeet on youtube") as OfflineCommand.PlayYouTube
        assertEquals("Rabindra sangeet", y3.query)
    }

    @Test
    fun matchesOtherCoreCommands() {
        assertEquals(OfflineCommand.FillOtp, OfflineIntentMatcher.match("fill otp"))
        assertEquals(OfflineCommand.FillOtp, OfflineIntentMatcher.match("ওটিপি বসাও"))
        assertEquals(OfflineCommand.CallNextFamily, OfflineIntentMatcher.match("call next"))
        assertEquals(OfflineCommand.ReadMessages, OfflineIntentMatcher.match("read my messages"))
        // Camera MUST win over Photos/Gallery when both words appear!
        assertEquals(OfflineCommand.TakePhoto, OfflineIntentMatcher.match("open camera and take a photo"))
        assertEquals(OfflineCommand.TakePhoto, OfflineIntentMatcher.match("open the camera and take photos"))
    }

    @Test
    fun matchesBilingualYesNoConfirmations() {
        assertEquals(ConfirmChoice.YES, BilingualConfirm.parse("হ্যাঁ"))
        assertEquals(ConfirmChoice.YES, BilingualConfirm.parse("হাঁ"))
        assertEquals(ConfirmChoice.YES, BilingualConfirm.parse("হা"))
        assertEquals(ConfirmChoice.YES, BilingualConfirm.parse("আচ্ছা ঠিক আছে"))
        assertEquals(ConfirmChoice.YES, BilingualConfirm.parse("জি"))
        assertEquals(ConfirmChoice.YES, BilingualConfirm.parse("haa"))
        assertEquals(ConfirmChoice.YES, BilingualConfirm.parse("yes please"))
        assertEquals(ConfirmChoice.YES, BilingualConfirm.parse("unknown", "yes"))

        assertEquals(ConfirmChoice.NO, BilingualConfirm.parse("না"))
        assertEquals(ConfirmChoice.NO, BilingualConfirm.parse("না থাক"))
        assertEquals(ConfirmChoice.NO, BilingualConfirm.parse("বাদ দাও"))
        assertEquals(ConfirmChoice.NO, BilingualConfirm.parse("thak"))
        assertEquals(ConfirmChoice.NO, BilingualConfirm.parse("no cancel"))
        assertEquals(ConfirmChoice.NO, BilingualConfirm.parse("unknown", "no"))
    }

    @Test
    fun buildsValidWavHeaderAndRmsMath() {
        val header = WavUtils.buildWavHeader(pcmDataSize = 32000, sampleRate = 16000)
        assertEquals(44, header.size)
        assertEquals("RIFF", String(header.copyOfRange(0, 4), Charsets.US_ASCII))
        assertEquals("WAVE", String(header.copyOfRange(8, 12), Charsets.US_ASCII))
        assertEquals("data", String(header.copyOfRange(36, 40), Charsets.US_ASCII))

        // Silence RMS = 0
        val silent = ByteArray(320)
        assertEquals(0.0, WavUtils.computeRms(silent, silent.size), 0.01)

        // Constant +1000 sample (little-endian: 0xE8, 0x03) -> RMS = 1000.0
        val tone = ByteArray(200)
        var i = 0
        while (i < tone.size) {
            tone[i] = 0xE8.toByte()
            tone[i + 1] = 0x03.toByte()
            i += 2
        }
        assertEquals(1000.0, WavUtils.computeRms(tone, tone.size), 0.5)
        assertTrue(WavUtils.levelBars(1000.0, 260.0).contains("▮"))
        assertEquals("▁▁▁▁", WavUtils.levelBars(0.0, 260.0))
    }

    @Test
    fun repairsPhoneticWhisperSlipsAcrossCommands() {
        // "call maa" misheard as "kolna" -> CallContactByName("na") -> phonetic matches "Maa" / "Ma"
        val p1 = OfflineIntentMatcher.match("kolna") as OfflineCommand.CallContactByName
        assertTrue(ContactsHelper.matchesName("Maa", p1.query))
        assertTrue(ContactsHelper.matchesName("Ma", p1.query))

        val p2 = OfflineIntentMatcher.match("kal rahul") as OfflineCommand.CallContactByName
        assertTrue(ContactsHelper.matchesName("Rahul", p2.query))

        val p3 = OfflineIntentMatcher.match("kholo utube plai bgmi") as OfflineCommand.PlayYouTube
        assertEquals("BGMI", p3.query.uppercase())

        val p4 = OfflineIntentMatcher.match("open you tube and play Karan Aujla music") as OfflineCommand.PlayYouTube
        assertEquals("Karan Aujla music", p4.query)

        val p5 = OfflineIntentMatcher.match("watsap msg Priya hello") as OfflineCommand.WhatsAppSend
        assertTrue(ContactsHelper.matchesName("Priya", p5.query))
        assertEquals("hello", p5.message)

        assertEquals(OfflineCommand.OpenCamera, OfflineIntentMatcher.match("opan camra"))
    }

    @Test
    fun matchesUniversalScreenPilotCommands() {
        assertEquals(OfflineCommand.TakePhoto, OfflineIntentMatcher.match("open camera and take a photo"))
        assertEquals(OfflineCommand.TakePhoto, OfflineIntentMatcher.match("take a photo"))
        assertEquals(OfflineCommand.TakePhoto, OfflineIntentMatcher.match("click a photo"))
        assertEquals(OfflineCommand.OpenCamera, OfflineIntentMatcher.match("open camera"))

        assertEquals(OfflineCommand.ScrollScreen("down"), OfflineIntentMatcher.match("scroll down"))
        assertEquals(OfflineCommand.ScrollScreen("up"), OfflineIntentMatcher.match("scroll up"))
        assertEquals(OfflineCommand.GoBack, OfflineIntentMatcher.match("go back"))
        assertEquals(OfflineCommand.GoHome, OfflineIntentMatcher.match("go home"))

        val v1 = OfflineIntentMatcher.match("open youtube and play a video") as OfflineCommand.TapOrdinalItem
        assertEquals(1, v1.ordinal)
        assertTrue(v1.openYouTubeFirst)

        val v3 = OfflineIntentMatcher.match("play the third video from the top") as OfflineCommand.TapOrdinalItem
        assertEquals(3, v3.ordinal)

        val vLast = OfflineIntentMatcher.match("open the last video") as OfflineCommand.TapOrdinalItem
        assertEquals(-1, vLast.ordinal)
    }

    @Test
    fun matchesOpeningAnyInstalledApp() {
        val a1 = OfflineIntentMatcher.match("open zomato") as OfflineCommand.OpenAnyApp
        assertEquals("zomato", a1.appName)

        val a2 = OfflineIntentMatcher.match("open Swiggy app") as OfflineCommand.OpenAnyApp
        assertEquals("Swiggy", a2.appName)

        val a3 = OfflineIntentMatcher.match("launch Instagram") as OfflineCommand.OpenAnyApp
        assertEquals("Instagram", a3.appName)

        val a4 = OfflineIntentMatcher.match("জোমাটো খোলো") as OfflineCommand.OpenAnyApp
        assertEquals("জোমাটো", a4.appName)

        // Non-app phrases must NOT turn into OpenAnyApp
        val notApp = OfflineIntentMatcher.match("open a video")
        assertTrue(notApp is OfflineCommand.TapOrdinalItem)
    }

    @Test
    fun matchesScrollDirectionsBankingModeAndSmartPaymentShield() {
        assertEquals(OfflineCommand.ScrollScreen("left"), OfflineIntentMatcher.match("scroll left"))
        assertEquals(OfflineCommand.ScrollScreen("right"), OfflineIntentMatcher.match("swipe right"))
        assertEquals(OfflineCommand.PauseHelperForBanking, OfflineIntentMatcher.match("banking mode"))
        assertEquals(OfflineCommand.PauseHelperForBanking, OfflineIntentMatcher.match("ব্যাংক মোড"))

        // Amazon shopping feed MUST stay allowed (NOT blocked!)
        assertTrue(
            !PrivacyGatekeeper.isSensitivePaymentScreen(
                "in.amazon.mShop.android.shopping",
                "CURRENT_APP: in.amazon.mShop.android.shopping\n[1] btn \"Search Amazon.in\"\n[2] card \"Rice 5kg Rs 350\""
            )
        )
        // Amazon Pay UPI PIN screen inside Amazon MUST be shielded!
        assertTrue(
            PrivacyGatekeeper.isSensitivePaymentScreen(
                "in.amazon.mShop.android.shopping",
                "CURRENT_APP: in.amazon.mShop.android.shopping\n[1] input \"Enter UPI PIN\"\n[2] btn \"Pay now\""
            )
        )
        // Dedicated banking/UPI apps remain hard-blocked
        assertTrue(PrivacyGatekeeper.isSensitivePaymentScreen("com.phonepe.app", "Home"))
    }

    @Test
    fun phase3ScamShieldAndVaultFormFillerWorkSafely() {
        // ScamShield offline rules
        val scam = ScamShield.analyzeOffline("URGENT: Your electricity will be disconnected tonight. Update KYC at http://bit.ly/fake-bill")
        assertEquals(ScamLevel.SCAM, scam.level)
        assertTrue(scam.score >= 45)

        val remoteScam = ScamShield.analyzeOffline("Install AnyDesk and share OTP now")
        assertEquals(ScamLevel.SCAM, remoteScam.level)

        val safeMsg = ScamShield.analyzeOffline("I will reach home by 7 PM today.")
        assertEquals(ScamLevel.SAFE, safeMsg.level)

        val aiVerdict = ScamShield.parseAiVerdict("VERDICT|SCAM|Fake courier link", safeMsg)
        assertEquals(ScamLevel.SCAM, aiVerdict.level)
        assertTrue(aiVerdict.checkedByAi)

        // Phase 3 VaultFormFiller: fills normal fields offline, NEVER card/OTP/PIN/password!
        val vault = listOf(
            VaultEntry("1", "FULL_NAME_1", "Full Name", "NAME", "Ramesh Ghosh"),
            VaultEntry("2", "PHONE_1", "Primary Phone", "PHONE", "9876543210"),
            VaultEntry("3", "EMAIL_1", "Email", "EMAIL", "ramesh@example.com"),
            VaultEntry("4", "ADDRESS_1", "Home Address", "ADDRESS", "12 Park Street"),
            VaultEntry("5", "AADHAAR_1", "Aadhaar", "ID", "123456789012")
        )
        assertEquals("Ramesh Ghosh", VaultFormFiller.matchFieldToVaultEntry("Patient Name", vault)?.secretValue)
        assertEquals("12 Park Street", VaultFormFiller.matchFieldToVaultEntry("Street Address", vault)?.secretValue)
        assertEquals("ramesh@example.com", VaultFormFiller.matchFieldToVaultEntry("Email address", vault)?.secretValue)
        // Sensitive payment/password fields MUST return null
        assertEquals(null, VaultFormFiller.matchFieldToVaultEntry("CVV", vault))
        assertEquals(null, VaultFormFiller.matchFieldToVaultEntry("Enter UPI PIN", vault))
        assertEquals(null, VaultFormFiller.matchFieldToVaultEntry("Card Number", vault))
        assertEquals(null, VaultFormFiller.matchFieldToVaultEntry("Password", vault))
        // Spoken mask never exposes full phone or Aadhaar
        assertTrue(VaultFormFiller.maskValueForSpeech(vault[4]).contains("9012"))
        assertTrue(!VaultFormFiller.maskValueForSpeech(vault[4]).contains("12345678"))

        // Phase 3 voice intents
        assertEquals(OfflineCommand.FillForm, OfflineIntentMatcher.match("fill form"))
        assertEquals(OfflineCommand.FillForm, OfflineIntentMatcher.match("ফর্ম পূরণ করো"))
        assertTrue(OfflineIntentMatcher.match("alert family") is OfflineCommand.AlertFamily)
        assertTrue(OfflineIntentMatcher.match("is this a scam") is OfflineCommand.CheckScam)
        assertTrue(OfflineIntentMatcher.match("এটা কি স্ক্যাম") is OfflineCommand.CheckScam)
    }
}
