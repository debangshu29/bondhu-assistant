package com.bondhu.assistant

import android.graphics.Rect
import com.bondhu.assistant.accessibility.ScreenElement
import com.bondhu.assistant.actions.SearchDeepLinks
import com.bondhu.assistant.vision.PrivacyBadgeBuilder
import com.bondhu.assistant.vision.VisionAgentProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchV42HardeningTest {

    @Test
    fun adaptiveVisionResolution_sharpensPricingAndCompressesLaunchers() {
        assertFalse(PrivacyBadgeBuilder.shouldUseHighResPricing("com.sec.android.app.launcher", "Phone Messages Camera"))
        assertFalse(PrivacyBadgeBuilder.shouldUseHighResPricing("com.android.settings", "Wi-Fi Display"))
        assertTrue(PrivacyBadgeBuilder.shouldUseHighResPricing("com.flipkart.android", "Amul Ice Cream ₹90 MRP ₹100 Cart"))
        assertTrue(PrivacyBadgeBuilder.shouldUseHighResPricing("com.application.zomato", "Subtotal ₹240 Delivery Fee ₹25"))
    }

    @Test
    fun readOnlySensitiveTextViews_areMaskedWhileHarmlessButtonsStayReadable() {
        val r = Rect(0, 0, 120, 40)
        val roPhone = PrivacyBadgeBuilder.buildBadgeForElement(
            ScreenElement(1, "text", "9876543210", r, isEditable = false, isScrollable = false, nodeRef = null),
            emptyList(), emptyList()
        )
        assertEquals("[PHONE HIDDEN]", roPhone?.badgeText)

        val roPan = PrivacyBadgeBuilder.buildBadgeForElement(
            ScreenElement(2, "text", "PAN: ABCDE1234F", r, isEditable = false, isScrollable = false, nodeRef = null),
            emptyList(), emptyList()
        )
        assertEquals("[PAN HIDDEN]", roPan?.badgeText)

        // Harmless buttons MUST NOT be masked!
        val rechargeBtn = PrivacyBadgeBuilder.buildBadgeForElement(
            ScreenElement(3, "btn", "Mobile Recharge", r, isEditable = false, isScrollable = false, nodeRef = null),
            emptyList(), emptyList()
        )
        assertNull(rechargeBtn)
        assertFalse(PrivacyBadgeBuilder.containsSensitiveLiteral("Mobile Recharge"))
        assertFalse(PrivacyBadgeBuilder.containsSensitiveLiteral("Call Phone"))
    }

    @Test
    fun searchDeepLinks_buildsExactDirectSearchUrisAndSkipsUnsupportedApps() {
        val yt = SearchDeepLinks.buildSearchUri("YouTube", "Karan Aujla")
        assertNotNull(yt)
        assertEquals("com.google.android.youtube", yt!!.first)
        assertTrue(yt.second.contains("search_query=Karan+Aujla"))

        val amz = SearchDeepLinks.buildSearchUri("Amazon", "laptop under 40000")
        assertEquals("in.amazon.mShop.android.shopping", amz!!.first)
        assertTrue(amz.second.contains("k=laptop+under+40000"))

        val fk = SearchDeepLinks.buildSearchUri("Flipkart Minutes", "ice cream")
        assertEquals("com.flipkart.android", fk!!.first)
        assertTrue(fk.second.contains("q=ice+cream"))

        val zom = SearchDeepLinks.buildSearchUri("Zomato", "chicken shawarma")
        assertEquals("com.application.zomato", zom!!.first)

        assertNull(SearchDeepLinks.buildSearchUri("Ownly", "chicken shawarma"))
    }

    @Test
    fun v421PayLoopYesApprovalAndBillBreakdownRules() {
        // Real Whisper replies observed in the user's 31 Dec Flipkart Minutes log!
        assertTrue(VisionAgentProtocol.isExplicitYesApproval("হ্যাঁ"))
        assertTrue(VisionAgentProtocol.isExplicitYesApproval("হে"))
        assertTrue(VisionAgentProtocol.isExplicitYesApproval("আ, যেস"))
        assertTrue(VisionAgentProtocol.isExplicitYesApproval("Yes"))
        assertTrue(VisionAgentProtocol.isExplicitYesApproval("ok proceed"))
        assertFalse(VisionAgentProtocol.isExplicitYesApproval("no"))
        assertFalse(VisionAgentProtocol.isExplicitYesApproval("না থাক"))
        assertFalse(VisionAgentProtocol.isExplicitYesApproval("check another app"))

        val prompt = VisionAgentProtocol.buildVisionSystemPrompt()
        assertTrue(prompt.contains("BOLD BLACK price", ignoreCase = true))
        assertTrue(prompt.contains("Bill Details", ignoreCase = true))
        assertTrue(prompt.contains("Back arrow", ignoreCase = true))
    }
}
