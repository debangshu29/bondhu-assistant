package com.bondhu.assistant

import com.bondhu.assistant.actions.CheckoutFeeInspector
import com.bondhu.assistant.actions.PaymentGateDecision
import com.bondhu.assistant.actions.SafeCardPaymentEngine
import com.bondhu.assistant.privacy.AppLegitimacyChecker
import com.bondhu.assistant.privacy.AppTrustLevel
import com.bondhu.assistant.vision.VisionAction
import com.bondhu.assistant.vision.VisionAgentProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * End-to-end replay QA tests simulating real Indian app flows (Flipkart Minutes, Ownly,
 * Zomato, MyJio, WBSEDCL, brand-clone phishing apps, and Android 15 system dialogs) without
 * needing live API keys or logged-in accounts on the emulator.
 */
class VisionFlowReplayTest {

    @Test
    fun flipkartMinutesIceCreamReplay_blocksSilentAddAndParsesSmallCartFee() {
        // Step 1: Gemini Vision returns a valid structured JSON TapMark on "Add"
        val jsonAdd = """
            {
              "reflect": "Found Amul Butterscotch Gold 700ml at Rs 260.",
              "plan": "[✓] Open Flipkart Minutes [ ] Confirm before adding",
              "note": "Flipkart Minutes: Amul Butterscotch Gold 700ml = Rs 260",
              "action": "TAP_MARK",
              "mark": 14,
              "reason": "Add Amul Butterscotch Gold to cart"
            }
        """.trimIndent()
        val decision = VisionAgentProtocol.parseDecision(jsonAdd)
        assertTrue(decision.action is VisionAction.TapMark)
        val tap = decision.action as VisionAction.TapMark
        assertTrue(VisionAgentProtocol.isAddToCartAction("Add", tap.reason))

        // Step 2: Explicit user approval allows Add once
        assertTrue(VisionAgentProtocol.isExplicitAddApproval("হ্যাঁ অ্যাড করো"))
        assertTrue(VisionAgentProtocol.isExplicitAddApproval("yes add it"))
        assertFalse(VisionAgentProtocol.isExplicitAddApproval("check another app"))

        // Step 3: Cart shows small cart fee & shortfall
        val cartText = """
            Amul Magnum Truffle Rs 90
            Small cart fee ₹15
            Add ₹60 more for free delivery
            Total Payable: ₹105
        """.trimIndent()
        val report = CheckoutFeeInspector.inspect(cartText)
        assertEquals(15, report.smallCartFeeRs)
        assertEquals(60, report.freeDeliveryShortfallRs)
        val advice = report.smartFeeAdvice().orEmpty()
        assertTrue(advice.contains("₹15"))
        assertTrue(advice.contains("₹60"))
        assertTrue(advice.contains("another app", ignoreCase = true))
    }

    @Test
    fun ownlyAndZomatoReplay_taskSwitchAndPoliteExitBreakOldLoop() {
        assertTrue(VisionAgentProtocol.isNewTaskOrAppSwitch("go to blinkit"))
        assertTrue(VisionAgentProtocol.isNewTaskOrAppSwitch("অন্য অ্যাপ খোলো"))
        assertTrue(VisionAgentProtocol.isNewTaskOrAppSwitch("try another app"))
        assertFalse(VisionAgentProtocol.isNewTaskOrAppSwitch("check coupon on this screen"))

        assertTrue(VisionAgentProtocol.isDoneNothingElse("আর কিছু চাই না, রেখে দিন"))
        assertTrue(VisionAgentProtocol.isDoneNothingElse("nothing else thanks, leave it"))
        assertFalse(VisionAgentProtocol.isDoneNothingElse("show more options"))
    }

    @Test
    fun appLegitimacyReplay_separatesOfficialFromUnverifiedAndCatchesClones() {
        // Verified official apps
        val myJio = AppLegitimacyChecker.evaluateSignals("com.jio.myjio", "MyJio", "com.android.vending", false)
        assertEquals(AppTrustLevel.KNOWN_OFFICIAL, myJio.level)
        assertTrue(myJio.isTrusted)

        val wbsedcl = AppLegitimacyChecker.evaluateSignals("in.wbsedcl.sahayogi", "Vidyut Sahayogi", "com.android.vending", false)
        assertEquals(AppTrustLevel.KNOWN_OFFICIAL, wbsedcl.level)
        assertTrue(wbsedcl.isTrusted)

        // Legit indie Play Store app: safe to browse, but soft-warned before card auto-fill!
        val indie = AppLegitimacyChecker.evaluateSignals("com.woweats.app", "WowEats", "com.android.vending", false)
        assertEquals(AppTrustLevel.PLAY_STORE_UNVERIFIED, indie.level)
        assertFalse(indie.isTrusted)
        assertTrue(indie.isSafeToBrowse)
        val payDecision = SafeCardPaymentEngine.evaluateGate(indie, amountRs = 250, maxLimitRs = 5000)
        assertTrue(payDecision is PaymentGateDecision.NeedsWarningOverride)

        // Fake brand-clone / phishing look-alike even if on Play Store
        val fakeZomato = AppLegitimacyChecker.evaluateSignals("com.deals.fastfood.clone", "Zomato Free Offers", "com.android.vending", false)
        assertEquals(AppTrustLevel.UNKNOWN_SOURCE, fakeZomato.level)
        assertFalse(fakeZomato.isSafeToBrowse)
        assertTrue(fakeZomato.reason.contains("unofficial copy", ignoreCase = true))

        val fakeKyc = AppLegitimacyChecker.evaluateSignals("com.helper.kyc99", "SBI KYC Update", "com.android.vending", false)
        assertEquals(AppTrustLevel.UNKNOWN_SOURCE, fakeKyc.level)
        assertFalse(fakeKyc.isSafeToBrowse)

        // Pre-installed OS app remains trusted
        val systemSettings = AppLegitimacyChecker.evaluateSignals("com.android.settings", "Settings", "", true)
        assertEquals(AppTrustLevel.TRUSTED_STORE, systemSettings.level)
        assertTrue(systemSettings.isTrusted)
    }

    @Test
    fun android15SystemDialogDetection_triggersCleanTextMapFallback() {
        assertTrue(AppLegitimacyChecker.isSystemDialogPackage("com.android.permissioncontroller"))
        assertTrue(AppLegitimacyChecker.isSystemDialogPackage("com.google.android.permissioncontroller"))
        assertTrue(AppLegitimacyChecker.isSystemDialogPackage("com.android.systemui"))
        assertFalse(AppLegitimacyChecker.isSystemDialogPackage("com.flipkart.android"))
        assertFalse(AppLegitimacyChecker.isSystemDialogPackage("com.ownly.customer"))
    }
}
