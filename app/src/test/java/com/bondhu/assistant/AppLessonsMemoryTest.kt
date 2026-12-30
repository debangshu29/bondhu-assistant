package com.bondhu.assistant

import com.bondhu.assistant.core.AppLessonsMemory
import com.bondhu.assistant.vision.VisionAgentProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLessonsMemoryTest {

    @Test
    fun recordsDeduplicatesReinforcesAndScrubsPrivacySecrets() {
        val mem = AppLessonsMemory(context = null)
        val l1 = mem.recordLesson("com.application.zomato", "Use the top-left cross button to close promo popup", "NAVIGATION", nowMs = 1000L)
        val l2 = mem.recordLesson("com.application.zomato", "Use the top-left cross button to close promo popup", "NAVIGATION", nowMs = 2000L)
        assertEquals(1, mem.allLessons().size)
        assertEquals(2, l2?.hitCount)
        assertEquals("Zomato", l1?.appLabel)

        // Secrets MUST be scrubbed before saving any lesson!
        val scrubbed = mem.recordLesson(
            "com.flipkart.android",
            "User phone 9876543210 and Aadhaar 1234 5678 9012 got rejected on checkout",
            "USER_CORRECTION"
        )
        assertFalse(scrubbed?.lessonText.orEmpty().contains("9876543210"))
        assertFalse(scrubbed?.lessonText.orEmpty().contains("1234 5678 9012"))
    }

    @Test
    fun promptFormattingPrioritizesCurrentAppAndGlobalOnly() {
        val mem = AppLessonsMemory(context = null)
        mem.recordLesson("com.application.zomato", "Tap in-app back arrow instead of system back", "NAVIGATION")
        mem.recordLesson("com.flipkart.android", "Ignore yellow conditional price and read bold black price", "AI_LESSON")
        mem.recordLesson("global", "Always check full Bill Details before asking to pay", "AI_LESSON")

        val zomatoPrompt = mem.formatForPrompt("com.application.zomato")
        assertTrue(zomatoPrompt.contains("[Zomato]"))
        assertTrue(zomatoPrompt.contains("[All Apps]"))
        assertFalse(zomatoPrompt.contains("[Flipkart]"))
    }

    @Test
    fun userCorrectionDetectionAndJsonLessonExtractionWork() {
        assertTrue(AppLessonsMemory.isUserCorrection("No that is wrong, read bold black price"))
        assertTrue(AppLessonsMemory.isUserCorrection("ভুল, ওটা না বেশি দাম"))
        assertFalse(AppLessonsMemory.isUserCorrection("Yes add it"))

        val json = """
            {
              "reflection": "Found close button on Zomato popup.",
              "plan": "[✓] Close popup",
              "note": "",
              "lesson": "Zomato promo popup requires tapping top-right cross button",
              "action": "TAP_MARK",
              "mark": 3,
              "reason": "Close popup"
            }
        """.trimIndent()
        val decision = VisionAgentProtocol.parseDecision(json)
        assertEquals("Zomato promo popup requires tapping top-right cross button", decision.lesson)
    }
}
