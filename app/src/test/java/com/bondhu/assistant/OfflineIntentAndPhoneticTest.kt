package com.bondhu.assistant

import com.bondhu.assistant.actions.BilingualConfirm
import com.bondhu.assistant.actions.CheckoutFeeInspector
import com.bondhu.assistant.actions.ConfirmChoice
import com.bondhu.assistant.actions.ContactsHelper
import com.bondhu.assistant.actions.OfflineCommand
import com.bondhu.assistant.actions.OfflineIntentMatcher
import com.bondhu.assistant.actions.PaymentGateDecision
import com.bondhu.assistant.actions.SafeCardPaymentEngine
import com.bondhu.assistant.actions.SmartSearchAssistant
import com.bondhu.assistant.actions.VaultFormFiller
import com.bondhu.assistant.core.AutopilotParser
import com.bondhu.assistant.core.AutopilotStep
import com.bondhu.assistant.core.ConversationMemory
import com.bondhu.assistant.core.PhoneEnvironmentInspector
import com.bondhu.assistant.core.PhoneEnvironmentSnapshot
import com.bondhu.assistant.model.AiProviderConfig
import com.bondhu.assistant.model.AiProviderType
import com.bondhu.assistant.model.BillCategory
import com.bondhu.assistant.model.BillingCycle
import com.bondhu.assistant.model.HouseholdBillProfile
import com.bondhu.assistant.model.VaultCard
import com.bondhu.assistant.model.VaultEntry
import com.bondhu.assistant.notifications.MessageInbox
import com.bondhu.assistant.privacy.AppLegitimacyChecker
import com.bondhu.assistant.privacy.AppTrustLevel
import com.bondhu.assistant.privacy.OfficialSourceWhitelist
import com.bondhu.assistant.privacy.PrivacyGatekeeper
import com.bondhu.assistant.privacy.ScamLevel
import com.bondhu.assistant.privacy.ScamShield
import com.bondhu.assistant.reminders.BillAlarmScheduler
import com.bondhu.assistant.security.CryptoVault
import com.bondhu.assistant.accessibility.ScreenElement
import com.bondhu.assistant.vision.PrivacyBadgeBuilder
import com.bondhu.assistant.vision.VisionAction
import com.bondhu.assistant.vision.VisionAgentProtocol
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

    @Test
    fun phase4WhitelistFeesSmartSearchAndCardSafety() {
        // 1. Official-source whitelist
        assertTrue(OfficialSourceWhitelist.isTrustedPackageForPayment("in.amazon.mShop.android.shopping"))
        assertTrue(OfficialSourceWhitelist.isTrustedPackageForPayment("com.application.zomato"))
        assertTrue(OfficialSourceWhitelist.isTrustedPackageForPayment("cx.indianoil.in"))
        assertTrue(OfficialSourceWhitelist.isTrustedPackageForPayment("com.cesc.app"))
        assertTrue(!OfficialSourceWhitelist.isTrustedPackageForPayment("com.fake.shadyapp"))
        assertTrue(!OfficialSourceWhitelist.isTrustedPackageForPayment("com.phonepe.app"))
        assertTrue(OfficialSourceWhitelist.isTrustedUrl("https://www.amazon.in/checkout"))
        assertTrue(OfficialSourceWhitelist.isTrustedUrl("https://cesc.co.in/bill"))
        assertTrue(!OfficialSourceWhitelist.isTrustedUrl("https://amazon-kyc-refund.xyz/pay"))

        // 2. Checkout fee inspector detects COD / cash handling fees
        val feeReport = CheckoutFeeInspector.inspect("Order Total ₹459\nCash handling fee ₹15\nCash on delivery\nCredit Card")
        assertEquals(459, feeReport.totalAmountRs)
        assertEquals(15, feeReport.codExtraFeeRs)
        assertTrue(feeReport.hasExtraCashFee)
        assertTrue(feeReport.hasCashOption)
        assertTrue(feeReport.hasCardOption)
        assertTrue(feeReport.buildWarningMessage("Amazon").contains("₹15"))

        val noFeeReport = CheckoutFeeInspector.inspect("Grand Total ₹299\nCash on delivery")
        assertEquals(299, noFeeReport.totalAmountRs)
        assertTrue(!noFeeReport.hasExtraCashFee)

        // 3. Smart pre-search clarification & filtering
        val broadLaptop = SmartSearchAssistant.buildPlan("Amazon", "laptop")
        assertTrue(broadLaptop.needsClarification)
        assertTrue(SmartSearchAssistant.isGenericContinueAnswer("no just search"))
        assertTrue(!SmartSearchAssistant.isGenericContinueAnswer("HP under 40000"))

        val filteredBiryani = SmartSearchAssistant.buildPlan("Zomato", "cheapest biryani 4+ rating")
        assertTrue(!filteredBiryani.needsClarification)
        assertTrue(filteredBiryani.wantsCheapest)
        assertEquals(4.0f, filteredBiryani.minRating)
        assertTrue(filteredBiryani.searchText.lowercase().contains("biryani"))

        // 4. Dynamic Smart Trust & Safe Card Payment Gates (tightened v4.0: Play Store unverified gets soft warning!)
        val playStoreWowEats = AppLegitimacyChecker.evaluateSignals("com.woweats.app", "WowEats", "com.android.vending", false)
        assertEquals(AppTrustLevel.PLAY_STORE_UNVERIFIED, playStoreWowEats.level)
        assertTrue(!playStoreWowEats.isTrusted)
        assertTrue(playStoreWowEats.isSafeToBrowse)

        val sideloadUnknown = AppLegitimacyChecker.evaluateSignals("com.shady.apk", "FreeCash", "", false)
        assertEquals(AppTrustLevel.UNKNOWN_SOURCE, sideloadUnknown.level)
        assertTrue(!sideloadUnknown.isTrusted)

        SafeCardPaymentEngine.resetRetryGuardForTest()
        val card = VaultCard("c1", "Home HDFC", "HDFC", "DEBIT", "Ramesh Ghosh", "4242424242421234", "08/29", "456")
        assertTrue(SafeCardPaymentEngine.maskedCardSummary(card).contains("1234"))
        assertTrue(!SafeCardPaymentEngine.maskedCardSummary(card).contains("42424242"))

        // Unverified Play Store app (WowEats) under cap -> soft warning first, Allowed once user confirms!
        assertTrue(SafeCardPaymentEngine.evaluateGate(playStoreWowEats, 450, 5000, nowMs = 1000L) is PaymentGateDecision.NeedsWarningOverride)
        assertTrue(SafeCardPaymentEngine.evaluateGate(playStoreWowEats, 450, 5000, userOverrodeWarning = true, nowMs = 1000L) is PaymentGateDecision.Allowed)
        // Unknown sideloaded app under cap -> NeedsWarningOverride (user can still override!)
        assertTrue(SafeCardPaymentEngine.evaluateGate(sideloadUnknown, 450, 5000, nowMs = 1000L) is PaymentGateDecision.NeedsWarningOverride)
        assertTrue(SafeCardPaymentEngine.evaluateGate(sideloadUnknown, 450, 5000, userOverrodeWarning = true, nowMs = 1000L) is PaymentGateDecision.Allowed)
        // HARD SPENDING CAP (> ₹5000) -> ALWAYS HardBlocked, even with userOverrodeWarning = true!
        assertTrue(SafeCardPaymentEngine.evaluateGate(playStoreWowEats, 8500, 5000, userOverrodeWarning = true, nowMs = 1000L) is PaymentGateDecision.HardBlocked)
        assertTrue(SafeCardPaymentEngine.evaluateGate(sideloadUnknown, 8500, 5000, userOverrodeWarning = true, nowMs = 1000L) is PaymentGateDecision.HardBlocked)
        // P2P transfer -> ALWAYS HardBlocked!
        assertTrue(SafeCardPaymentEngine.evaluateGate(playStoreWowEats, 500, 5000, isP2PTransfer = true, nowMs = 1000L) is PaymentGateDecision.HardBlocked)
        // Duplicate retry within 3 minutes -> ALWAYS HardBlocked!
        SafeCardPaymentEngine.recordAttempt("com.woweats.app", 1200, nowMs = 1000L)
        assertTrue(SafeCardPaymentEngine.evaluateGate(playStoreWowEats, 1200, 5000, nowMs = 20_000L) is PaymentGateDecision.HardBlocked)
        assertTrue(SafeCardPaymentEngine.evaluateGate(playStoreWowEats, 1200, 5000, userOverrodeWarning = true, nowMs = 200_000L) is PaymentGateDecision.Allowed)

        // Wallet, Address, Verified Bill vs P2P detection
        val amazonCheckout = CheckoutFeeInspector.inspect("Delivering to: 12 Park Street, Kolkata\nAmazon Pay Balance\nCredit Card\nCash on Delivery\nGrand Total ₹999")
        assertEquals("Amazon Pay Balance", amazonCheckout.walletLabel)
        assertTrue(amazonCheckout.deliveryAddressHint?.contains("Park Street") == true)
        assertEquals(3, amazonCheckout.availableOptionsList().size)
        val elecBill = CheckoutFeeInspector.inspect("CESC Electricity Bill\nConsumer Number: 1234567890\nBill Amount ₹1,450")
        assertTrue(elecBill.isVerifiedBillScreen)
        assertTrue(!elecBill.isP2PTransferScreen)
        val p2p = CheckoutFeeInspector.inspect("Send money to Rahul\nEnter UPI ID")
        assertTrue(p2p.isP2PTransferScreen)
        assertTrue(!p2p.isVerifiedBillScreen)

        assertEquals(OfflineCommand.ListPaymentOptions, OfflineIntentMatcher.match("payment options"))
        assertEquals(OfflineCommand.ForcePayCash, OfflineIntentMatcher.match("cash is okay"))

        // 5. Phase 4 voice intents
        val s1 = OfflineIntentMatcher.match("open amazon and search laptop") as OfflineCommand.SmartAppSearch
        assertEquals("amazon", s1.appName.lowercase())
        assertEquals("laptop", s1.query.lowercase())
        val s2 = OfflineIntentMatcher.match("search cheapest biryani 4+ rating on zomato") as OfflineCommand.SmartAppSearch
        assertEquals("zomato", s2.appName.lowercase())
        assertEquals(OfflineCommand.CheckCheckoutFees, OfflineIntentMatcher.match("check fees"))
        assertEquals(OfflineCommand.PayWithCash, OfflineIntentMatcher.match("pay via cash"))
        assertTrue(OfflineIntentMatcher.match("pay with card") is OfflineCommand.PayWithCard)
        assertEquals(OfflineCommand.BillOrServiceShortcut("GAS"), OfflineIntentMatcher.match("book gas cylinder"))
        assertEquals(OfflineCommand.BillOrServiceShortcut("ELECTRICITY"), OfflineIntentMatcher.match("electricity bill"))
        assertEquals(OfflineCommand.BillOrServiceShortcut("RECHARGE"), OfflineIntentMatcher.match("mobile recharge"))
        assertEquals(OfflineCommand.BillOrServiceShortcut("CAB"), OfflineIntentMatcher.match("book a cab"))

        // 6. PrivacyGatekeeper full redaction regression audit
        val scrubbed = PrivacyGatekeeper.sanitizeForCloud(
            "My card is 4242 4242 4242 1234, Aadhaar 1234 5678 9012, PAN ABCDE1234F, phone 9876543210, otp is 482910",
            emptyList()
        )
        assertTrue(!scrubbed.sanitizedText.contains("4242"))
        assertTrue(!scrubbed.sanitizedText.contains("9012"))
        assertTrue(!scrubbed.sanitizedText.contains("ABCDE1234F"))
        assertTrue(!scrubbed.sanitizedText.contains("9876543210"))
        assertTrue(!scrubbed.sanitizedText.contains("482910"))
        assertTrue(scrubbed.redactionCount >= 5)
    }

    @Test
    fun v11AutopilotClassifierAndStepParser() {
        // Multi-step goal detection
        assertTrue(AutopilotParser.looksLikeMultiStepGoal("open Zomato and search for the cheapest chicken biryani above 4 rating"))
        assertTrue(AutopilotParser.looksLikeMultiStepGoal("open Rapido and book a ride till Tittagarh police station"))
        assertTrue(AutopilotParser.looksLikeMultiStepGoal("proceed to buy and tell me the billing amount and payment options"))
        assertTrue(AutopilotParser.looksLikeMultiStepGoal("open Amazon and find laptop"))
        assertTrue(!AutopilotParser.looksLikeMultiStepGoal("Call Maa"))
        assertTrue(!AutopilotParser.looksLikeMultiStepGoal("Volume up"))

        // Step parsing
        val sOpen = AutopilotParser.parseStep("STEP:OPEN_APP|Rapido") as AutopilotStep.OpenApp
        assertEquals("Rapido", sOpen.appName)
        val sType = AutopilotParser.parseStep("STEP:TYPE_SEARCH|3|chicken biryani") as AutopilotStep.TypeAndSearch
        assertEquals(3, sType.index)
        assertEquals("chicken biryani", sType.text)
        assertTrue(sType.submit)
        val sDrop = AutopilotParser.parseStep("STEP:TYPE|2|Tittagarh police station") as AutopilotStep.TypeAndSearch
        assertEquals(2, sDrop.index)
        assertTrue(!sDrop.submit)
        val sTap = AutopilotParser.parseStep("STEP:TAP|7|Continue button") as AutopilotStep.Tap
        assertEquals(7, sTap.index)
        val sAsk = AutopilotParser.parseStep("STEP:ASK_USER|Bike ₹45, Auto ₹78, Cab ₹140 — কোনটা নেবেন?") as AutopilotStep.AskUser
        assertTrue(sAsk.question.contains("₹45"))
        val sDone = AutopilotParser.parseStep("STEP:DONE|Added cheapest chicken shawarma!") as AutopilotStep.Done
        assertTrue(sDone.summary.contains("shawarma"))

        // Risky button detection
        assertTrue(AutopilotParser.isRiskyButtonLabel("Place your order"))
        assertTrue(AutopilotParser.isRiskyButtonLabel("Confirm booking"))
        assertTrue(AutopilotParser.isRiskyButtonLabel("Book Bike"))
        assertTrue(AutopilotParser.isRiskyButtonLabel("Pay now"))
        assertTrue(!AutopilotParser.isRiskyButtonLabel("Proceed to buy"))
        assertTrue(!AutopilotParser.isRiskyButtonLabel("Continue"))
        assertTrue(!AutopilotParser.isRiskyButtonLabel("Add to cart"))

        // Stuck-screen fingerprint check
        val fpA = AutopilotParser.screenFingerprint("com.rapido.passenger", "[1] btn \"Drop\"\n[2] card \"Bike\"")
        val fpB = AutopilotParser.screenFingerprint("com.rapido.passenger", "[1] btn \"Drop\"\n[2] card \"Bike\"")
        val fpC = AutopilotParser.screenFingerprint("com.rapido.passenger", "[1] btn \"Confirm\"\n[2] card \"Auto ₹78\"")
        assertEquals(fpA, fpB)
        assertTrue(fpA != fpC)
        assertTrue(AutopilotParser.looksLikeMultiStepGoal("recharge my phone and select the plan"))
    }

    @Test
    fun v13DynamicMultiKeyDeduplicatesAndPreservesOrder() {
        val cfg = AiProviderConfig(
            type = AiProviderType.GEMINI,
            enabled = true,
            apiKey = "key_one",
            backupApiKey = "key_two",
            apiKeys = listOf("key_one", "key_two", "key_three", "  ", "key_two", "key_four"),
            model = "gemini-3.8-flash"
        )
        assertEquals(listOf("key_one", "key_two", "key_three", "key_four"), cfg.allKeys())
    }

    @Test
    fun v20VisionProtocolBoundaryAndDecisionParser() {
        // Hard banking & UPI boundary
        assertTrue(VisionAgentProtocol.isBankOrUpiRequest("open Google Pay"))
        assertTrue(VisionAgentProtocol.isBankOrUpiRequest("launch PhonePe"))
        assertTrue(VisionAgentProtocol.isBankOrUpiRequest("open YONO"))
        assertTrue(VisionAgentProtocol.isBankOrUpiRequest("open SuperMoney"))
        assertTrue(VisionAgentProtocol.isBankOrUpiRequest("pay via Paytm"))
        assertTrue(VisionAgentProtocol.isBankOrUpiRequest("GPay খোলো"))
        assertTrue(!VisionAgentProtocol.isBankOrUpiRequest("open Amazon and search laptop"))
        assertTrue(!VisionAgentProtocol.isBankOrUpiRequest("open Zomato and find biryani"))
        assertTrue(!VisionAgentProtocol.isBankOrUpiRequest("open Rapido and book a ride"))

        // Risky button detection
        assertTrue(VisionAgentProtocol.isRiskyLabel("Place your order"))
        assertTrue(VisionAgentProtocol.isRiskyLabel("Pay ₹459"))
        assertTrue(VisionAgentProtocol.isRiskyLabel("Confirm Ride"))
        assertTrue(!VisionAgentProtocol.isRiskyLabel("Proceed to Buy"))
        assertTrue(!VisionAgentProtocol.isRiskyLabel("Continue"))

        // REFLECT + PLAN + ACTION parsing across all action types
        val dOpen = VisionAgentProtocol.parseDecision(
            """
            REFLECT: On home screen, need to open Zomato.
            PLAN: [ ] Open Zomato [ ] Search biryani
            ACTION:OPEN_APP|Zomato
            """.trimIndent()
        )
        assertTrue(dOpen.reflection.contains("home screen"))
        assertTrue(dOpen.checklist.contains("Zomato"))
        assertEquals(VisionAction.OpenApp("Zomato"), dOpen.action)

        val dTap = VisionAgentProtocol.parseDecision("ACTION:TAP_MARK|12|Search icon")
        assertEquals(VisionAction.TapMark(12, "Search icon"), dTap.action)

        val dXY = VisionAgentProtocol.parseDecision("ACTION:TAP_XY|910|140|Close ad")
        assertEquals(VisionAction.TapXY(910, 140, "Close ad"), dXY.action)

        val dSearch = VisionAgentProtocol.parseDecision("ACTION:TYPE_SEARCH|4|iPhone 18 Pro")
        assertEquals(VisionAction.TypeMark(4, "iPhone 18 Pro", submit = true), dSearch.action)

        val dType = VisionAgentProtocol.parseDecision("ACTION:TYPE|7|Tittagarh police station")
        assertEquals(VisionAction.TypeMark(7, "Tittagarh police station", submit = false), dType.action)

        assertEquals(VisionAction.Scroll("down"), VisionAgentProtocol.parseDecision("ACTION:SCROLL|down").action)
        assertEquals(VisionAction.Back, VisionAgentProtocol.parseDecision("ACTION:BACK").action)
        assertEquals(VisionAction.Home, VisionAgentProtocol.parseDecision("ACTION:HOME").action)

        val dAsk = VisionAgentProtocol.parseDecision("ACTION:ASK_USER|Bike ₹45 or Auto ₹78?")
        assertEquals(VisionAction.AskUser("Bike ₹45 or Auto ₹78?"), dAsk.action)

        val dDone = VisionAgentProtocol.parseDecision("ACTION:DONE|Added item to cart!")
        assertEquals(VisionAction.Done("Added item to cart!"), dDone.action)

        val dRefuse = VisionAgentProtocol.parseDecision("ACTION:REFUSE|UPI app blocked")
        assertEquals(VisionAction.RefuseBoundary("UPI app blocked"), dRefuse.action)

        // Smart out-of-range XY clamping
        val dClamp = VisionAgentProtocol.parseDecision("ACTION:TAP_XY|1500|0|Edge")
        assertEquals(VisionAction.TapXY(1000, 0, "Edge"), dClamp.action)
    }

    @Test
    fun v20PrivacyBadgesMatchOrFlagSensitiveFields() {
        assertTrue(PrivacyBadgeBuilder.isSensitiveField("Mobile number"))
        assertTrue(PrivacyBadgeBuilder.isSensitiveField("Aadhaar Number"))
        assertTrue(PrivacyBadgeBuilder.isSensitiveField("PAN card"))
        assertTrue(PrivacyBadgeBuilder.isSensitiveField("Card Number"))
        assertTrue(PrivacyBadgeBuilder.isSensitiveField("CVV"))
        assertTrue(PrivacyBadgeBuilder.isSensitiveField("Password"))
        assertTrue(PrivacyBadgeBuilder.isSensitiveField("Enter OTP"))
        assertTrue(!PrivacyBadgeBuilder.isSensitiveField("Search Amazon.in"))
        assertTrue(!PrivacyBadgeBuilder.isSensitiveField("Patient Name"))
        assertTrue(!PrivacyBadgeBuilder.isSensitiveField("Delivery Address"))

        val vault = listOf(
            VaultEntry("1", "PHONE_1", "Primary Phone", "PHONE", "9876543210"),
            VaultEntry("2", "AADHAAR_1", "Aadhaar", "ID", "123456789012")
        )
        val cards = listOf(
            VaultCard("c1", "Home HDFC", "HDFC", "DEBIT", "Ramesh", "4242424242421234", "08/29", "456")
        )
        val emptyRect = android.graphics.Rect(0, 0, 0, 0)

        // Matched phone -> GREEN badge with ZERO raw digits leaked!
        val phoneOk = PrivacyBadgeBuilder.buildBadgeForElement(
            ScreenElement(1, "input", "Mobile number 9876543210", emptyRect, isEditable = true, isScrollable = false, nodeRef = null),
            vault, cards
        )
        assertTrue(phoneOk != null && phoneOk.isMatch)
        assertTrue(phoneOk!!.badgeText.contains("PHONE_1") && phoneOk.badgeText.contains("✓"))
        assertTrue(!phoneOk.badgeText.contains("9876543210"))

        // Empty Aadhaar -> RED badge!
        val aadhaarEmpty = PrivacyBadgeBuilder.buildBadgeForElement(
            ScreenElement(2, "input", "Aadhaar Number", emptyRect, isEditable = true, isScrollable = false, nodeRef = null),
            vault, cards
        )
        assertTrue(aadhaarEmpty != null && !aadhaarEmpty.isMatch)
        assertTrue(aadhaarEmpty!!.badgeText.contains("EMPTY"))

        // Wrong digits in phone -> RED CHECK badge!
        val phoneBad = PrivacyBadgeBuilder.buildBadgeForElement(
            ScreenElement(3, "input", "Phone 11111", emptyRect, isEditable = true, isScrollable = false, nodeRef = null),
            vault, cards
        )
        assertTrue(phoneBad != null && !phoneBad.isMatch)
        assertTrue(phoneBad!!.badgeText.contains("CHECK"))

        // Matched card -> GREEN masked last-4 only!
        val cardOk = PrivacyBadgeBuilder.buildBadgeForElement(
            ScreenElement(4, "input", "Card Number 4242424242421234", emptyRect, isEditable = true, isScrollable = false, nodeRef = null),
            vault, cards
        )
        assertTrue(cardOk != null && cardOk.isMatch)
        assertTrue(cardOk!!.badgeText.contains("•••• 1234"))
        assertTrue(!cardOk.badgeText.contains("4242"))

        // Non-sensitive input -> null (no badge needed)
        val searchBox = PrivacyBadgeBuilder.buildBadgeForElement(
            ScreenElement(5, "input", "Search biryani", emptyRect, isEditable = true, isScrollable = false, nodeRef = null),
            vault, cards
        )
        assertEquals(null, searchBox)
    }

    @Test
    fun v201BengaliAndBanglishVisionTriggersAndBoundaries() {
        // Pure Bengali multi-step Vision Agent goals (must trigger even WITHOUT ML Kit!)
        assertTrue(AutopilotParser.looksLikeMultiStepGoal("জোমাটো খুলে বিরিয়ানি দেখাও"))
        assertTrue(AutopilotParser.looksLikeMultiStepGoal("জোমাটো থেকে সবচেয়ে কম দামের চিকেন বিরিয়ানি খোঁজো"))
        assertTrue(AutopilotParser.looksLikeMultiStepGoal("অ্যামাজনে গিয়ে ল্যাপটপ দেখো"))
        assertTrue(AutopilotParser.looksLikeMultiStepGoal("ফ্লিপকার্ট খুলে আইফোন খুঁজে কার্টে দাও"))
        assertTrue(AutopilotParser.looksLikeMultiStepGoal("র‍্যাপিডো খুলে টিটাগড় স্টেশনে যাব"))
        assertTrue(AutopilotParser.looksLikeMultiStepGoal("কার্টে গিয়ে মোট দাম আর পেমেন্ট অপশন বলো"))
        assertTrue(AutopilotParser.looksLikeMultiStepGoal("আমার ফোন রিচার্জ করে প্ল্যান দেখাও"))
        assertTrue(AutopilotParser.looksLikeMultiStepGoal("ব্লিঙ্কিট থেকে দুধ আনো"))
        assertTrue(AutopilotParser.looksLikeMultiStepGoal("সুইগি ওপেন করে ভালো রেটিং ওয়ালা খাবার দেখাও"))

        // Banglish multi-step Vision Agent goals
        assertTrue(AutopilotParser.looksLikeMultiStepGoal("zomato khule biryani dekhao"))
        assertTrue(AutopilotParser.looksLikeMultiStepGoal("amazon e giye laptop khojo"))
        assertTrue(AutopilotParser.looksLikeMultiStepGoal("flipkart theke kom damer phone kine dao"))
        assertTrue(AutopilotParser.looksLikeMultiStepGoal("rapido khule station e gari dako"))
        assertTrue(AutopilotParser.looksLikeMultiStepGoal("cart e giye bill koto dekho"))

        // Simple short offline commands & casual chat must NOT hijack into Vision Agent!
        assertTrue(!AutopilotParser.looksLikeMultiStepGoal("কল মা"))
        assertTrue(!AutopilotParser.looksLikeMultiStepGoal("ফোন খোলো"))
        assertTrue(!AutopilotParser.looksLikeMultiStepGoal("জোমাটো খোলো"))
        assertTrue(!AutopilotParser.looksLikeMultiStepGoal("আজকের আবহাওয়া কেমন?"))
        assertTrue(!AutopilotParser.looksLikeMultiStepGoal("বাড়ি গিয়ে কী খাবো?"))

        // Bengali & Banglish banking/UPI hard boundary!
        assertTrue(VisionAgentProtocol.isBankOrUpiRequest("গুগল পে খুলে বিল দাও"))
        assertTrue(VisionAgentProtocol.isBankOrUpiRequest("ফোনপে খোলো"))
        assertTrue(VisionAgentProtocol.isBankOrUpiRequest("পেটিএম চালাও"))
        assertTrue(VisionAgentProtocol.isBankOrUpiRequest("ব্যাংক অ্যাপ খোলো"))
        assertTrue(VisionAgentProtocol.isBankOrUpiRequest("রাহুলকে টাকা পাঠাও"))
        assertTrue(VisionAgentProtocol.isBankOrUpiRequest("gpay khule balance dekho"))
        assertTrue(VisionAgentProtocol.isBankOrUpiRequest("phonepe chalao"))
        assertTrue(VisionAgentProtocol.isBankOrUpiRequest("taka pathao"))
        assertTrue(!VisionAgentProtocol.isBankOrUpiRequest("জোমাটো খুলে বিরিয়ানি দেখাও"))
        assertTrue(!VisionAgentProtocol.isBankOrUpiRequest("অ্যামাজন খুলে ল্যাপটপ খোঁজো"))
    }

    @Test
    fun v210HouseholdBillsCarrierDetectionAndMaskedContext() {
        // Real verified WBSEDCL package name (no outdated package!)
        assertTrue(OfficialSourceWhitelist.isTrustedPackageForPayment("in.wbsedcl.sahayogi"))
        assertTrue(!OfficialSourceWhitelist.isTrustedPackageForPayment("com.wbsedcl.vidyutsahayogi"))
        assertTrue(OfficialSourceWhitelist.isTrustedPackageForPayment("com.jio.myjio"))
        assertTrue(OfficialSourceWhitelist.isTrustedPackageForPayment("cx.indianoil.in"))
        assertTrue(OfficialSourceWhitelist.isTrustedPackageForPayment("com.lic.liccustomer"))

        // Carrier normalization & smart recharge app selection
        assertEquals("Jio", PhoneEnvironmentInspector.normalizeCarrierName("JIO 4G"))
        assertEquals("Airtel", PhoneEnvironmentInspector.normalizeCarrierName("airtel india"))
        assertEquals("Vi", PhoneEnvironmentInspector.normalizeCarrierName("Vodafone Idea"))

        val installed = listOf(
            "com.jio.myjio" to "MyJio",
            "com.flipkart.android" to "Flipkart",
            "cx.indianoil.in" to "IndianOil ONE"
        )
        assertEquals("com.jio.myjio", PhoneEnvironmentInspector.pickBestRechargeApp("Jio", installed)?.first)
        // Falls back cleanly to any installed telecom hub if exact carrier app isn't present
        assertEquals("com.jio.myjio", PhoneEnvironmentInspector.pickBestRechargeApp("BSNL", installed)?.first)

        // Masked prompt context: ZERO raw Consumer IDs, skips dormant LIC & auto-debit health insurance!
        val bills = listOf(
            HouseholdBillProfile("1", "Home Electricity", BillCategory.ELECTRICITY, "WBSEDCL", "9876543210", billingCycle = BillingCycle.QUARTERLY, enabled = true),
            HouseholdBillProfile("2", "Health Insurance", BillCategory.HEALTH_INSURANCE, "Auto", "POL999888", billingCycle = BillingCycle.AUTO_DEBIT, enabled = true, reminderOnly = true),
            HouseholdBillProfile("3", "LIC Premium", BillCategory.LIC, "LIC", "LIC111222", billingCycle = BillingCycle.YEARLY, enabled = false, reminderOnly = true)
        )
        val env = PhoneEnvironmentSnapshot(
            simCarrier = "Jio",
            installedTrustedApps = installed,
            bestRechargeApp = "com.jio.myjio" to "MyJio",
            bestBbpsBillHub = "com.jio.myjio" to "MyJio"
        )
        val ctx = PhoneEnvironmentInspector.buildPromptContext(env, bills)
        assertTrue(ctx.contains("SIM_CARRIER: Jio"))
        assertTrue(ctx.contains("PREFERRED_RECHARGE_APP: MyJio"))
        assertTrue(ctx.contains("QUARTERLY"))
        assertTrue(ctx.contains("••••3210"))
        assertTrue(!ctx.contains("9876543210"))
        assertTrue(!ctx.contains("LIC Premium"))
        assertTrue(!ctx.contains("Health Insurance"))
        assertTrue(ctx.contains("NEVER guess or open Google Pay"))

        // Household bill voice intents (English + Bengali)
        assertEquals(OfflineCommand.BillOrServiceShortcut("AIRFIBER"), OfflineIntentMatcher.match("pay jio airfiber bill"))
        assertEquals(OfflineCommand.BillOrServiceShortcut("AIRFIBER"), OfflineIntentMatcher.match("এয়ারফাইবার বিল"))
        assertEquals(OfflineCommand.BillOrServiceShortcut("FASTAG"), OfflineIntentMatcher.match("fastag recharge"))
        assertEquals(OfflineCommand.BillOrServiceShortcut("FASTAG"), OfflineIntentMatcher.match("ফাস্ট্যাগ রিচার্জ"))
        assertEquals(OfflineCommand.BillOrServiceShortcut("ELECTRICITY"), OfflineIntentMatcher.match("wbsedcl bill"))
        assertEquals(OfflineCommand.BillOrServiceShortcut("INCOME_TAX"), OfflineIntentMatcher.match("income tax reminder"))
        assertEquals(OfflineCommand.BillOrServiceShortcut("LIC"), OfflineIntentMatcher.match("lic premium"))
        assertTrue(AutopilotParser.looksLikeMultiStepGoal("recharge my phone 349"))
        assertTrue(AutopilotParser.looksLikeMultiStepGoal("pay jio airfiber bill"))
    }

    @Test
    fun v220WhisperGarbledGuardOpenAndDoAndLocalIdMatch() {
        // Real hallucinations from user's log MUST be rejected cleanly!
        assertTrue(WavUtils.isGarbledTranscript("립카드 오븠인 구름"))
        assertTrue(WavUtils.isGarbledTranscript("मिनिट से टैप करूँ"))
        assertTrue(WavUtils.isGarbledTranscript("Привет друг"))
        assertTrue(WavUtils.isGarbledTranscript("مرحبا"))
        assertTrue(WavUtils.isGarbledTranscript("?"))
        // Valid English, Bengali, and Banglish MUST be accepted!
        assertTrue(!WavUtils.isGarbledTranscript("Open MyJio and recharge 349"))
        assertTrue(!WavUtils.isGarbledTranscript("জোমাটো খুলে বিরিয়ানি দেখাও"))
        assertTrue(!WavUtils.isGarbledTranscript("Flipkart Minutes open koro"))
        assertTrue(!WavUtils.isGarbledTranscript("হ্যাঁ"))

        // Real user commands from Copy All log MUST trigger Vision Agent!
        assertTrue(AutopilotParser.looksLikeMultiStepGoal("Open my Jio and recharge on my phone number the 349 plan"))
        assertTrue(AutopilotParser.looksLikeMultiStepGoal("আমি কি বল্লা মাই জিও খুলে প্লান্টা সেট করে উটার পেমিন্ট"))
        assertTrue(AutopilotParser.looksLikeMultiStepGoal("open Amazon and pick one item and add to cart and go to the payment section"))
        assertTrue(AutopilotParser.looksLikeMultiStepGoal("tap on Minutes"))
        assertTrue(AutopilotParser.looksLikeMultiStepGoal("Flipkart Minutes open"))

        // Local ID verification: confirms match WITHOUT leaking raw Consumer ID or phone number!
        val bills = listOf(
            HouseholdBillProfile("1", "Home WBSEDCL", BillCategory.ELECTRICITY, "WBSEDCL", "401234567", registeredPhone = "9876543210", enabled = true)
        )
        val report = PhoneEnvironmentInspector.buildLocalIdMatchReport(
            screenText = "Consumer ID: 401234567\nMobile: +91 9876543210\nAmount Due: Rs 1240",
            bills = bills,
            vaultEntries = emptyList()
        )
        assertTrue(report.contains("Home WBSEDCL Consumer ID ✓ MATCHES"))
        assertTrue(report.contains("Home WBSEDCL Mobile ✓ MATCHES"))
        assertTrue(!report.contains("401234567"))
        assertTrue(!report.contains("9876543210"))
    }

    @Test
    fun v230SmartBrainPrioritizesWorkingVisionModelAndRules() {
        // Verified live Gemini Flash Vision model MUST sit at #1 (no invented dead names!)
        assertEquals("gemini-2.5-flash-lite", AiProviderType.GEMINI.defaultModel)
        assertEquals("gemini-2.5-flash-lite", AiProviderType.GEMINI.fallbackModels.first())

        // Tightened v3.0 Vision system prompt MUST enforce core safety & quality rules!
        val prompt = VisionAgentProtocol.buildVisionSystemPrompt()
        assertTrue(prompt.contains("Broad items"))
        assertTrue(prompt.contains("Ownly"))
        assertTrue(prompt.contains("Domino's"))
        assertTrue(prompt.contains("Cart remove"))
        assertTrue(prompt.contains("Value/Popular/True 5G"))
        assertTrue(prompt.contains("USER_LANGUAGE_PREF"))
        assertTrue(prompt.contains("Pure general questions"))
    }

    @Test
    fun v240DeepCompareNotebookAndCouponRules() {
        val dNote = VisionAgentProtocol.parseDecision(
            """
            REFLECT: Scrolled Zomato search results for chicken shawarma.
            PLAN: [✓] Search Zomato [ ] Check coupons [ ] Compare Ownly
            NOTE: [Zomato] Shawarma House ₹149 4.3★ coupon -₹40 = ~₹125
            ACTION:OPEN_APP|Ownly
            """.trimIndent()
        )
        assertEquals("[Zomato] Shawarma House ₹149 4.3★ coupon -₹40 = ~₹125", dNote.note)
        assertEquals(VisionAction.OpenApp("Ownly"), dNote.action)

        val dEmptyNote = VisionAgentProtocol.parseDecision(
            """
            REFLECT: Closed promo banner.
            PLAN: [ ] Search shawarma
            NOTE: NONE
            ACTION:TAP_MARK|5|Search bar
            """.trimIndent()
        )
        assertEquals("", dEmptyNote.note)
        assertEquals(VisionAction.TapMark(5, "Search bar"), dEmptyNote.action)

        val prompt = VisionAgentProtocol.buildVisionSystemPrompt()
        assertTrue(prompt.contains("DEEP COMPARE & COUPONS"))
        assertTrue(prompt.contains("cross-app comparisons"))
        assertTrue(prompt.contains("NOTEBOOK"))
        assertTrue(prompt.contains("View Coupons"))
    }

    @Test
    fun v241AntiLoopRepeatQuestionDetectorWorksGenerically() {
        assertTrue(
            VisionAgentProtocol.isLikelyRepeatedQuestion(
                "Found Chicken Shawarma Fold ₹65 under ₹100. Should I add this?",
                "Under ₹100 there is Chicken Shawarma Fold ₹65. Want to add this?"
            )
        )
        assertTrue(
            !VisionAgentProtocol.isLikelyRepeatedQuestion(
                "Found Chicken Shawarma Fold ₹65. Should I add this?",
                "Cart total is ₹145 with ₹15 COD fee. Pay by Debit Card or Cash?"
            )
        )
        assertTrue(VisionAgentProtocol.buildVisionSystemPrompt().contains("never repeat the same question"))
    }

    @Test
    fun v250FiltersAllowedTruncatedOutputsRetryAndWaitClamped() {
        // Food/shopping filters MUST NEVER trigger risky pause!
        assertTrue(!VisionAgentProtocol.isRiskyLabel("Pure Veg"))
        assertTrue(!VisionAgentProtocol.isRiskyLabel("Pure Veg Pure Veg"))
        assertTrue(!VisionAgentProtocol.isRiskyLabel("Remove Pure Veg filter"))
        assertTrue(!VisionAgentProtocol.isRiskyLabel("Remove item from cart"))
        // Real destructive/financial actions MUST stay guarded!
        assertTrue(VisionAgentProtocol.isRiskyLabel("Delete account"))
        assertTrue(VisionAgentProtocol.isRiskyLabel("Remove card"))
        assertTrue(VisionAgentProtocol.isRiskyLabel("Place Order"))
        assertTrue(VisionAgentProtocol.isRiskyLabel("Pay ₹349"))

        // Truncated/malformed AI output from real phone log MUST become RetryParse, NEVER AskUser!
        assertTrue(VisionAgentProtocol.parseDecision("PLAN: [✓] Open Zomato [").action is VisionAction.RetryParse)
        assertTrue(VisionAgentProtocol.parseDecision("PLAN: [✓] Open JioMart [").action is VisionAction.RetryParse)
        assertTrue(VisionAgentProtocol.parseDecision("REF").action is VisionAction.RetryParse)
        assertTrue(VisionAgentProtocol.parseDecision("ACTION:TAP_MARK|").action is VisionAction.RetryParse)

        // Real WAIT action safely clamped to 1..4s
        assertEquals(VisionAction.Wait(2), VisionAgentProtocol.parseDecision("ACTION:WAIT|2").action)
        assertEquals(VisionAction.Wait(4), VisionAgentProtocol.parseDecision("ACTION:WAIT|99").action)
        assertTrue(VisionAgentProtocol.buildVisionSystemPrompt().contains("SEARCH IN ENGLISH"))
    }

    @Test
    fun v300HardenedOtpPaymentPrivacyCryptoJsonAndAlarms() {
        // 1. Smart OTP extractor MUST skip card last-4 & Rs amounts!
        assertEquals("849201", MessageInbox.extractOtpCode("Your card ending 4321 OTP for Rs 1250 is 849201. Do not share."))
        assertEquals("482910", MessageInbox.extractOtpCode("482910 is your OTP for login"))
        assertEquals("112233", MessageInbox.extractOtpCode("Txn Rs 5000 on A/c XX9988. ওটিপি হল 112233"))

        // 2. Payment engine: amountRs == null MUST warn (never silently skip ₹5,000 cap!)
        SafeCardPaymentEngine.resetRetryGuardForTest()
        val trusted = AppLegitimacyChecker.evaluateSignals("in.amazon.mShop.android.shopping", "Amazon", "com.android.vending", false)
        assertTrue(SafeCardPaymentEngine.evaluateGate(trusted, amountRs = null, maxLimitRs = 5000) is PaymentGateDecision.NeedsWarningOverride)
        assertTrue(SafeCardPaymentEngine.evaluateGate(trusted, amountRs = null, maxLimitRs = 5000, userOverrodeWarning = true) is PaymentGateDecision.Allowed)
        // Multi-key persistent retry guard: alternating 2 payments MUST NOT clear the first!
        SafeCardPaymentEngine.recordAttempt("com.app.a", 500, nowMs = 1000L)
        SafeCardPaymentEngine.recordAttempt("com.app.b", 600, nowMs = 2000L)
        assertTrue(SafeCardPaymentEngine.evaluateGate(trusted.copy(packageName = "com.app.a"), 500, 5000, nowMs = 5000L) is PaymentGateDecision.HardBlocked)
        assertTrue(SafeCardPaymentEngine.evaluateGate(trusted.copy(packageName = "com.app.b"), 600, 5000, nowMs = 5000L) is PaymentGateDecision.HardBlocked)

        // 3. Read-only privacy masking on non-editable TextViews!
        val r = android.graphics.Rect(0, 0, 100, 40)
        val roAadhaar = PrivacyBadgeBuilder.buildBadgeForElement(
            ScreenElement(1, "text", "Aadhaar: 1234 5678 9012", r, isEditable = false, isScrollable = false, nodeRef = null),
            emptyList(), emptyList()
        )
        assertEquals("[AADHAAR HIDDEN]", roAadhaar?.badgeText)
        val roCard = PrivacyBadgeBuilder.buildBadgeForElement(
            ScreenElement(2, "text", "Card 4242 4242 4242 1234", r, isEditable = false, isScrollable = false, nodeRef = null),
            emptyList(), emptyList()
        )
        assertEquals("[CARD HIDDEN]", roCard?.badgeText)
        val roPhone = PrivacyBadgeBuilder.buildBadgeForElement(
            ScreenElement(3, "text", "Call +91 9876543210", r, isEditable = false, isScrollable = false, nodeRef = null),
            emptyList(), emptyList()
        )
        assertEquals("[PHONE HIDDEN]", roPhone?.badgeText)

        // 4. Expanded banking/UPI/authenticator blocklist + keyword fallback
        assertTrue(PrivacyGatekeeper.isBlockedPackage("money.super.payments"))
        assertTrue(PrivacyGatekeeper.isBlockedPackage("money.jupiter"))
        assertTrue(PrivacyGatekeeper.isBlockedPackage("com.unionbank.ecommerce.mobile.android"))
        assertTrue(PrivacyGatekeeper.isBlockedPackage("com.dreamplug.androidapp"))
        assertTrue(PrivacyGatekeeper.isBlockedPackage("com.google.android.apps.authenticator2"))
        assertTrue(PrivacyGatekeeper.isBlockedPackage("com.example.mybank.netbanking"))
        assertTrue(!PrivacyGatekeeper.isBlockedPackage("com.ownly.customer"))

        // 5. PBKDF2 PIN hashing + legacy SHA-256 verification compatibility
        val salt = CryptoVault.generateSaltHex()
        val pbkdf2Hash = CryptoVault.hashPin("4829", salt)
        assertTrue(pbkdf2Hash.startsWith("pbkdf2:"))
        assertTrue(CryptoVault.verifyPin("4829", salt, pbkdf2Hash))
        assertTrue(!CryptoVault.verifyPin("0000", salt, pbkdf2Hash))
        assertTrue(!CryptoVault.isLegacyPinHash(pbkdf2Hash))
        val legacyHash = java.security.MessageDigest.getInstance("SHA-256")
            .digest("$salt:1234".toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        assertTrue(CryptoVault.isLegacyPinHash(legacyHash))
        assertTrue(CryptoVault.verifyPin("1234", salt, legacyHash))

        // 6. Native structured JSON Vision parser (zero pipe-splitting fragility!)
        val jsonDecision = VisionAgentProtocol.parseDecision(
            """
            {"reflection":"Found Ownly results","plan":"[✓] Open Ownly [ ] Check coupon","note":"[Ownly] Shawarma ₹65","action":"TAP_MARK","mark":7,"reason":"Add item"}
            """.trimIndent()
        )
        assertEquals("Found Ownly results", jsonDecision.reflection)
        assertEquals("[Ownly] Shawarma ₹65", jsonDecision.note)
        assertEquals(VisionAction.TapMark(7, "Add item"), jsonDecision.action)

        val jsonWait = VisionAgentProtocol.parseDecision(
            """{"reflection":"Loading","plan":"wait","action":"WAIT","seconds":9}"""
        )
        assertEquals(VisionAction.Wait(4), jsonWait.action)

        // 7. Whisper silence trimmer cuts leading/trailing quiet frames cleanly
        val silence = ByteArray(3200 * 5) // 500ms zeros
        val loud = ByteArray(3200 * 3)
        var idx = 0
        while (idx < loud.size) { loud[idx] = 0xE8.toByte(); loud[idx + 1] = 0x03.toByte(); idx += 2 }
        val combined = silence + loud + silence
        val trimmed = WavUtils.trimSilencePcm(combined, 220.0)
        assertTrue(trimmed.size < combined.size)
        assertTrue(trimmed.size >= loud.size)

        // 8. Real BillAlarmScheduler computes future due timestamps cleanly (and skips AS_NEEDED/disabled!)
        val now = 1_798_600_000_000L // Dec 2026
        val itr = HouseholdBillProfile("itr", "Income Tax", BillCategory.INCOME_TAX, billingCycle = BillingCycle.YEARLY, dueDay = 15, dueMonth = 7, enabled = true, reminderOnly = true)
        val elecQ = HouseholdBillProfile("e", "WBSEDCL", BillCategory.ELECTRICITY, billingCycle = BillingCycle.QUARTERLY, dueDay = 10, enabled = true)
        val gas = HouseholdBillProfile("g", "Indane", BillCategory.GAS_LPG, billingCycle = BillingCycle.AS_NEEDED, enabled = true)
        val licOff = HouseholdBillProfile("l", "LIC", BillCategory.LIC, billingCycle = BillingCycle.YEARLY, dueDay = 1, dueMonth = 5, enabled = false)
        assertTrue((BillAlarmScheduler.computeNextDueMillis(itr, now) ?: 0L) > now)
        assertTrue((BillAlarmScheduler.computeNextDueMillis(elecQ, now) ?: 0L) > now)
        assertEquals(null, BillAlarmScheduler.computeNextDueMillis(gas, now))
        assertEquals(null, BillAlarmScheduler.computeNextDueMillis(licOff, now))
    }

    @Test
    fun v310ConversationMemoryScrubsExpiresAndResolvesFollowUps() {
        val mem = ConversationMemory(maxTurns = 4, maxCandidates = 3, ttlMs = 30 * 60 * 1000L)
        val t0 = 1_000_000L

        // Secrets MUST be scrubbed before saving to RAM!
        mem.recordUser("Call 9876543210 and check card 4242 4242 4242 1234", "ownly", t0)
        mem.recordAssistant("Found Chicken Shawarma Fold ₹65", "ownly", t0 + 1000L)
        mem.recordCandidate("[Ownly] Chicken Shawarma Fold ₹65", t0 + 1000L)
        mem.recordUser("Compare it on Zomato", "ownly", t0 + 2000L)

        val block = mem.buildContextBlock(t0 + 5000L)
        assertTrue(block.contains("CONVERSATION_MEMORY"))
        assertTrue(block.contains("Compare it on Zomato"))
        assertTrue(block.contains("RECENT_CANDIDATES_REMEMBERED"))
        assertTrue(block.contains("Chicken Shawarma Fold ₹65"))
        assertTrue(!block.contains("9876543210"))
        assertTrue(!block.contains("4242"))

        // Max turns bounding keeps newest turns
        mem.recordUser("Turn 4", "zomato", t0 + 3000L)
        mem.recordUser("Turn 5", "zomato", t0 + 4000L)
        assertEquals(4, mem.turnCount(t0 + 5000L))

        // Auto-expiry after 30 minutes drops stale turns & candidates cleanly
        val after31Min = t0 + (31 * 60 * 1000L)
        assertEquals("", mem.buildContextBlock(after31Min))
        assertEquals(0, mem.turnCount(after31Min))

        // Explicit clear wipes everything immediately
        mem.recordUser("hello", "", t0)
        mem.clear()
        assertEquals("", mem.buildContextBlock(t0))
        assertTrue(VisionAgentProtocol.buildVisionSystemPrompt().contains("CONVERSATION_MEMORY"))
    }

    @Test
    fun v311JsonFieldFallbacksNoiseFilteringAndUnionEaseBlock() {
        // Real gemini-flash-lite-latest quirk: putting ASK_USER/DONE text in "text" or "reason" instead of "message"!
        val askInText = VisionAgentProtocol.parseDecision(
            """{"reflection":"Found items","plan":"ask","action":"ASK_USER","text":"Under 150 I found two biryani options."}"""
        )
        assertEquals(VisionAction.AskUser("Under 150 I found two biryani options."), askInText.action)

        val doneInReason = VisionAgentProtocol.parseDecision(
            """{"reflection":"Finished","plan":"done","action":"DONE","reason":"Opened Ownly!"}"""
        )
        assertEquals(VisionAction.Done("Opened Ownly!"), doneInReason.action)

        val openInText = VisionAgentProtocol.parseDecision(
            """{"reflection":"Need app","plan":"open","action":"OPEN_APP","text":"Ownly"}"""
        )
        assertEquals(VisionAction.OpenApp("Ownly"), openInText.action)

        // Truly missing TAP_MARK mark MUST still return RetryParse with diagnostic snippet
        val badTap = VisionAgentProtocol.parseDecision("""{"reflection":"tap","plan":"p","action":"TAP_MARK","mark":0}""").action
        assertTrue(badTap is VisionAction.RetryParse && badTap.rawPreview.contains("TAP_MARK"))

        // Noise app filtering in PhoneEnvironmentInspector
        val noisyEnv = PhoneEnvironmentSnapshot(
            simCarrier = "Jio",
            installedTrustedApps = listOf(
                "com.ownly.customer" to "Ownly",
                "com.application.zomato" to "Zomato",
                "com.ea.simcity" to "SimCity",
                "com.hp.print" to "HP Print Service Plugin",
                "com.unionbank.app" to "Union ease"
            ),
            bestRechargeApp = null,
            bestBbpsBillHub = null
        )
        val ctx = PhoneEnvironmentInspector.buildPromptContext(noisyEnv, emptyList())
        assertTrue(ctx.contains("Ownly"))
        assertTrue(ctx.contains("Zomato"))
        assertTrue(!ctx.contains("SimCity"))
        assertTrue(!ctx.contains("HP Print Service Plugin"))
        assertTrue(!ctx.contains("Union ease"))

        // Union ease / Vyom package keywords blocked
        assertTrue(PrivacyGatekeeper.isBlockedPackage("com.infrasoft.uboi.unionease"))
        assertTrue(PrivacyGatekeeper.isBlockedPackage("com.uboi.vyom"))
    }

    @Test
    fun v320TaskSwitchTrapAddGuardAndIndianCartFeeTips() {
        // Task-switch & polite exit detection (breaks out of trapped old goals!)
        assertTrue(VisionAgentProtocol.isNewTaskOrAppSwitch("go to Blinkit"))
        assertTrue(VisionAgentProtocol.isNewTaskOrAppSwitch("change app and search there"))
        assertTrue(VisionAgentProtocol.isNewTaskOrAppSwitch("অন্য অ্যাপ খোলো"))
        assertTrue(!VisionAgentProtocol.isNewTaskOrAppSwitch("check fees"))
        assertTrue(!VisionAgentProtocol.isNewTaskOrAppSwitch("yes"))
        assertTrue(VisionAgentProtocol.isDoneNothingElse("আর কিছু চাই না, রেখে দিন"))
        assertTrue(VisionAgentProtocol.isDoneNothingElse("nothing else thanks"))

        // Add-to-cart permission gate (never silently tap Add without user approval!)
        assertTrue(VisionAgentProtocol.isAddToCartAction("Add", "add ice cream"))
        assertTrue(VisionAgentProtocol.isAddToCartAction("Add to cart", "cart"))
        assertTrue(!VisionAgentProtocol.isAddToCartAction("Add new address", "address"))
        assertTrue(!VisionAgentProtocol.isAddToCartAction("Apply", "add filter"))
        assertTrue(VisionAgentProtocol.isExplicitAddApproval("হ্যাঁ"))
        assertTrue(VisionAgentProtocol.isExplicitAddApproval("yes add it"))
        assertTrue(!VisionAgentProtocol.isExplicitAddApproval("show me more options"))

        // Smart Indian handling/small-cart fee + free-delivery threshold advice
        val cartReport = CheckoutFeeInspector.inspect("Cart Total ₹90\nSmall cart fee ₹30\nAdd ₹60 more for free delivery")
        assertEquals(30, cartReport.smallCartFeeRs)
        assertEquals(60, cartReport.freeDeliveryShortfallRs)
        val advice = cartReport.smartFeeAdvice().orEmpty()
        assertTrue(advice.contains("₹30"))
        assertTrue(advice.contains("₹60"))
        assertTrue(advice.contains("another app"))
    }
}
