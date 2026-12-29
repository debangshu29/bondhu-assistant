package com.bondhu.assistant

import com.bondhu.assistant.actions.BilingualConfirm
import com.bondhu.assistant.actions.ConfirmChoice
import com.bondhu.assistant.actions.ContactsHelper
import com.bondhu.assistant.actions.OfflineCommand
import com.bondhu.assistant.actions.OfflineIntentMatcher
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
        assertEquals(OfflineCommand.OpenCamera, OfflineIntentMatcher.match("open camera and take a photo"))
        assertEquals(OfflineCommand.OpenCamera, OfflineIntentMatcher.match("open the camera and take photos"))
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
}
