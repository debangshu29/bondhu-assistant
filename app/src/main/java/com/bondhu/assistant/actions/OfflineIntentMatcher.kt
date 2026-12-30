package com.bondhu.assistant.actions

import android.media.AudioManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed class OfflineCommand {
    data object StopSpeakingOrCancel : OfflineCommand()
    data class AdjustVolume(val direction: Int) : OfflineCommand()
    data object OpenWifi : OfflineCommand()
    data object OpenDisplayTextSize : OfflineCommand()
    data object OpenGallery : OfflineCommand()
    data object OpenCamera : OfflineCommand()
    data object TakePhoto : OfflineCommand()
    data object OpenPhoneApp : OfflineCommand()
    data object OpenSettings : OfflineCommand()
    data class OpenApp(val packageName: String, val friendlyName: String) : OfflineCommand()
    data class OpenAnyApp(val appName: String) : OfflineCommand()
    data class PlayYouTube(val query: String) : OfflineCommand()
    data class TapOrdinalItem(val ordinal: Int, val openYouTubeFirst: Boolean = false) : OfflineCommand()
    data class ScrollScreen(val direction: String) : OfflineCommand()
    data object GoBack : OfflineCommand()
    data object GoHome : OfflineCommand()
    data object PauseHelperForBanking : OfflineCommand()
    data class CheckScam(val text: String) : OfflineCommand()
    data object FillForm : OfflineCommand()
    data class AlertFamily(val reason: String) : OfflineCommand()
    data class SmartAppSearch(val appName: String, val query: String) : OfflineCommand()
    data object CheckCheckoutFees : OfflineCommand()
    data object ListPaymentOptions : OfflineCommand()
    data class PayWithCard(val cardHint: String) : OfflineCommand()
    data object PayWithCash : OfflineCommand()
    data object ForcePayCash : OfflineCommand()
    data class BillOrServiceShortcut(val category: String) : OfflineCommand()
    data object CallFamily : OfflineCommand()
    data object CallNextFamily : OfflineCommand()
    data class CallContactByName(val query: String) : OfflineCommand()
    data class WhatsAppCall(val query: String, val isVideo: Boolean) : OfflineCommand()
    data class WhatsAppSend(val query: String, val message: String) : OfflineCommand()
    data object ReadMessages : OfflineCommand()
    data object FillOtp : OfflineCommand()
    data object OpenLearning : OfflineCommand()
    data object ListReminders : OfflineCommand()
    data class QuickAddReminder(val title: String, val hour: Int, val minute: Int) : OfflineCommand()
    data class InstantReply(val text: String) : OfflineCommand()
}

/**
 * Fast Bengali / English / Banglish offline intent matcher.
 * Normalizes Bengali-script command words (e.g. "কল রাহুল" -> "call রাহুল", "ওপেন ফোন" -> "open phone")
 * so spoken commands execute 100% LOCALLY on the phone regardless of which script Google Speech chose!
 */
object OfflineIntentMatcher {

    private val timeFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("h:mm a", Locale.ENGLISH)
    }
    private val dateFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("EEEE, d MMMM", Locale.ENGLISH)
    }

    private val TIME_REGEX = Regex(
        """(\d{1,2})(?::(\d{2}))?\s*(am|pm|টা|টার|সকাল|দুপুর|বিকাল|বিকেল|সন্ধ্যা|রাত)?""",
        RegexOption.IGNORE_CASE
    )

    fun match(input: String): OfflineCommand? {
        val rawOrig = input.trim()
        if (rawOrig.isBlank()) return null

        // Normalize Bengali-script English words ("ওপেন ফোন" -> "open phone", "কল মা" -> "call মা")
        // AND repair common Whisper phonetic slips ("kolna" -> "call na", "kal rahul" -> "call rahul", "utube" -> "youtube")
        val bnNorm = BengaliPhonetic.normalizeBengaliCommands(rawOrig)
            .replace(Regex("[।,?!]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        val raw = BengaliPhonetic.normalizePhoneticEnglish(bnNorm)
        val t = raw.lowercase(Locale.ROOT)

        // Cancel / stop commands (checked first!)
        if (t in setOf("stop", "cancel", "no", "থামো", "থাম", "বন্ধ করো", "বাদ দাও", "না থাক", "থাক")) {
            return OfflineCommand.StopSpeakingOrCancel
        }

        // Phase 4: Payment options discovery, Checkout fee check, Cash (with fee override) vs Card, Bills & Gas/Cab
        if (hasAny(t, "payment option", "how can i pay", "how to pay", "check payment", "pay options", "পেমেন্ট অপশন", "কীভাবে পেমেন্ট")) {
            return OfflineCommand.ListPaymentOptions
        }
        if (hasAny(t, "check fee", "check fees", "cod fee", "cash fee", "extra fee", "checkout check", "ক্যাশ ফি", "কত ফি")) {
            return OfflineCommand.CheckCheckoutFees
        }
        if (hasAny(t, "cash is okay", "pay cash anyway", "still pay cash", "no pay via cash", "no pay cash", "extra fee is okay", "fine pay cash", "তবুও ক্যাশ", "ক্যাশেই দাও", "অতিরিক্ত ফি ঠিক আছে")) {
            return OfflineCommand.ForcePayCash
        }
        if (hasAny(t, "pay with cash", "pay by cash", "pay via cash", "cash on delivery", "pay on delivery", "choose cash", "ক্যাশে দাও", "ক্যাশ অন ডেলিভারি") || t == "cod") {
            return OfflineCommand.PayWithCash
        }
        if (hasAny(t, "pay with card", "pay by card", "pay via card", "use card", "credit card pay", "debit card pay", "কার্ডে পেমেন্ট", "কার্ড দিয়ে দাও", "কার্ডে দাও")) {
            val hint = raw.replace(Regex("""(?i)(pay\s+with|pay\s+by|pay\s+via|use|the|card|কার্ডে|পেমেন্ট|দিয়ে|দাও)"""), " ").trim()
            return OfflineCommand.PayWithCard(hint)
        }
        if (hasAny(t, "book gas", "gas cylinder", "order gas", "indane gas", "hp gas", "bharatgas", "গ্যাস বুক", "সিলিন্ডার")) {
            return OfflineCommand.BillOrServiceShortcut("GAS")
        }
        if (hasAny(t, "electricity bill", "electric bill", "power bill", "cesc bill", "wbsedcl", "vidyut sahayogi", "ইলেকট্রিসিটি বিল", "কারেন্ট বিল", "বিদ্যুৎ বিল")) {
            return OfflineCommand.BillOrServiceShortcut("ELECTRICITY")
        }
        if (hasAny(t, "airfiber", "air fiber", "jio fiber", "jiofiber", "broadband bill", "wifi bill", "এয়ারফাইবার", "এয়ারফাইবার", "এয়ার ফাইবার", "এয়ার ফাইবার", "ফাইবার বিল", "ওয়াইফাই বিল", "ওয়াইফাই বিল", "ব্রডব্যান্ড")) {
            return OfflineCommand.BillOrServiceShortcut("AIRFIBER")
        }
        if (hasAny(t, "fastag", "fast tag", "toll recharge", "ফাস্ট্যাগ", "ফাস্ট ট্যাগ")) {
            return OfflineCommand.BillOrServiceShortcut("FASTAG")
        }
        if (hasAny(t, "mobile recharge", "phone recharge", "recharge mobile", "prepaid recharge", "recharge my phone", "মোবাইল রিচার্জ", "ফোন রিচার্জ", "ফোনে রিচার্জ", "রিচার্জ")) {
            return OfflineCommand.BillOrServiceShortcut("RECHARGE")
        }
        if (hasAny(t, "credit card bill", "pay credit card", "ক্রেডিট কার্ড বিল")) {
            return OfflineCommand.BillOrServiceShortcut("CREDIT_CARD_BILL")
        }
        if (hasAny(t, "lic premium", "lic bill", "pay lic", "এলআইসি")) {
            return OfflineCommand.BillOrServiceShortcut("LIC")
        }
        if (hasAny(t, "income tax", "itr reminder", "tax filing", "ইনকাম ট্যাক্স", "আইটিআর")) {
            return OfflineCommand.BillOrServiceShortcut("INCOME_TAX")
        }
        if (hasAny(t, "book cab", "book a cab", "book uber", "book ola", "book auto", "ক্যাব বুক", "গাড়ি ডাকো")) {
            return OfflineCommand.BillOrServiceShortcut("CAB")
        }

        // Phase 4: Smart visible in-app search ("open amazon and search laptop", "search cheapest biryani on zomato")
        Regex("""(?i)^(?:open|launch)\s+([a-zA-Z0-9 .]+?)\s+(?:and\s+)?(?:search|find|look\s+for)\s+(?:for\s+)?(?:me\s+)?(?:the\s+)?(.+)$""").find(raw)?.let { m ->
            val app = m.groupValues[1].trim()
            val q = m.groupValues[2].trim()
            if (app.isNotBlank() && q.isNotBlank() && !app.equals("youtube", ignoreCase = true)) {
                return OfflineCommand.SmartAppSearch(app, q)
            }
        }
        Regex("""(?i)^(?:search|find)\s+(?:for\s+)?(?:the\s+)?(.+?)\s+(?:on|in)\s+([a-zA-Z0-9 .]+)$""").find(raw)?.let { m ->
            val q = m.groupValues[1].trim()
            val app = m.groupValues[2].trim()
            if (app.isNotBlank() && q.isNotBlank() && !app.equals("youtube", ignoreCase = true)) {
                return OfflineCommand.SmartAppSearch(app, q)
            }
        }

        // Phase 3: Scam check, Safe Vault Form-Filling, and Family Alert
        if (hasAny(t, "fill form", "fill the form", "fill my details", "auto fill", "autofill", "ফর্ম পূরণ", "ফর্ম ভর", "আমার তথ্য বসাও")) {
            return OfflineCommand.FillForm
        }
        if (hasAny(t, "alert family", "warn family", "tell family", "inform family", "ফ্যামিলিকে জানাও", "বাড়িতে জানাও")) {
            return OfflineCommand.AlertFamily("Asked Bondhu to alert family")
        }
        if (hasAny(t, "is this a scam", "is this scam", "check scam", "scam check", "check this link", "check link", "check message", "fraud check", "এটা কি স্ক্যাম", "স্ক্যাম চেক", "ফেক মেসেজ")) {
            return OfflineCommand.CheckScam(rawOrig)
        }

        // OTP helper ("fill otp", "enter otp", "ওটিপি বসাও")
        if (hasAny(t, "fill otp", "enter otp", "put otp", "use otp", "submit otp", "otp বসাও", "otp দাও", "otp এন্টার")) {
            return OfflineCommand.FillOtp
        }

        // Date / time instant answer
        if (hasAny(t, "what time", "time now", "কটা বাজে", "কয়টা বাজে", "সময় কত", "date today", "আজ কত তারিখ", "আজকের তারিখ")) {
            val now = Date()
            val timeStr = timeFormat.get()!!.format(now)
            val dateStr = dateFormat.get()!!.format(now)
            return OfflineCommand.InstantReply("এখন সময় $timeStr, আজ $dateStr।")
        }

        // Volume
        if (hasAny(t, "volume up", "louder", "increase volume", "সাউন্ড বাড়াও", "volume বাড়াও", "আওয়াজ বাড়াও", "জোরে করো")) {
            return OfflineCommand.AdjustVolume(AudioManager.ADJUST_RAISE)
        }
        if (hasAny(t, "volume down", "quieter", "decrease volume", "সাউন্ড কমাও", "volume কমাও", "আওয়াজ কমাও", "আস্তে করো")) {
            return OfflineCommand.AdjustVolume(AudioManager.ADJUST_LOWER)
        }
        if (hasAny(t, "mute", "silent", "চুপ", "মিউট", "সাইলেন্ট")) {
            return OfflineCommand.AdjustVolume(AudioManager.ADJUST_MUTE)
        }
        if (hasAny(t, "unmute", "sound on", "আওয়াজ চালু")) {
            return OfflineCommand.AdjustVolume(AudioManager.ADJUST_UNMUTE)
        }

        // Screen navigation & universal app control (instant offline!)
        if (hasAny(t, "banking mode", "bank mode", "pause helper", "pause accessibility", "turn off accessibility", "open bank", "ব্যাংক মোড", "হেল্পার বন্ধ")) {
            return OfflineCommand.PauseHelperForBanking
        }
        if (hasAny(t, "scroll down", "swipe down", "go down", "নিচে নামাও", "নিচে যাও", "স্ক্রল ডাউন")) {
            return OfflineCommand.ScrollScreen("down")
        }
        if (hasAny(t, "scroll up", "swipe up", "go up", "উপরে ওঠো", "উপরে যাও", "স্ক্রল আপ")) {
            return OfflineCommand.ScrollScreen("up")
        }
        if (hasAny(t, "scroll left", "swipe left", "go left", "বামে যাও", "বাঁদিকে যাও")) {
            return OfflineCommand.ScrollScreen("left")
        }
        if (hasAny(t, "scroll right", "swipe right", "go right", "ডানে যাও", "ডানদিকে যাও")) {
            return OfflineCommand.ScrollScreen("right")
        }
        if (hasAny(t, "go back", "press back", "পিছনে যাও", "ব্যাক করো") || t == "back") {
            return OfflineCommand.GoBack
        }
        if (hasAny(t, "go home", "home screen", "হোমে যাও", "হোম স্ক্রিন")) {
            return OfflineCommand.GoHome
        }

        // Ordinal card/video/chat selection ("play the third video from the top", "open the last video", "open a video")
        parseOrdinalVideoOrItem(t)?.let { ord ->
            val wantsYouTube = hasAny(t, "youtube")
            return OfflineCommand.TapOrdinalItem(ordinal = ord, openYouTubeFirst = wantsYouTube)
        }

        // YouTube search & play (MUST come BEFORE generic "open youtube"!)
        Regex("""(?i)(?:open\s+youtube\s+(?:and\s+)?)?(?:play|search|find)\s+(?:a\s+song\s+(?:of|by)\s+|song\s+|video\s+)?(.+?)\s+(?:on|in)\s+youtube""").find(raw)?.let { m ->
            val q = m.groupValues[1].trim()
            if (q.isNotBlank()) return OfflineCommand.PlayYouTube(q)
        }
        Regex("""(?i)open\s+youtube\s+(?:and\s+)?(?:play|search|find)\s+(?:a\s+song\s+(?:of|by)\s+|song\s+|video\s+)?(.+)""").find(raw)?.let { m ->
            val q = m.groupValues[1].trim()
            if (q.isNotBlank()) return OfflineCommand.PlayYouTube(q)
        }
        Regex("""(?i)^youtube\s+(?:play|search|music|song)\s+(.+)""").find(raw)?.let { m ->
            val q = m.groupValues[1].trim()
            if (q.isNotBlank()) return OfflineCommand.PlayYouTube(q)
        }
        if (hasAny(t, "youtube এ", "ইউটিউবে") && hasAny(t, "play", "song", "music", "চালাও", "খোঁজো", "সার্চ")) {
            val q = raw
                .replace(Regex("""(?i)(ইউটিউবে|youtube এ|song|চালাও|খোঁজো|সার্চ করো|play|open|youtube|and)"""), " ")
                .trim()
                .ifBlank { "music" }
            return OfflineCommand.PlayYouTube(q)
        }
        Regex("""(?i)^play\s+(?:a\s+song\s+(?:of|by)\s+|song\s+)?(.+)$""").find(raw)?.let { m ->
            val q = m.groupValues[1].trim()
            if (q.isNotBlank()) return OfflineCommand.PlayYouTube(q)
        }

        // Open Phone / Dialer app ("open phone", "phone kholo", "ওপেন ফোন")
        if (hasAny(t, "open phone", "open dialer", "phone app", "phone খোলো", "ফোন খোলো") ||
            t == "open phone app" || t == "dialer"
        ) {
            return OfflineCommand.OpenPhoneApp
        }

        // Phone help settings
        if (hasAny(t, "wifi", "wi-fi", "internet", "ইন্টারনেট", "নেট চালু", "নেট বন্ধ")) {
            return OfflineCommand.OpenWifi
        }
        if (hasAny(t, "text size", "font size", "bigger text", "brightness", "লেখা বড়", "টেক্সট বড়", "আলো বাড়াও", "ব্রাইটনেস", "display")) {
            return OfflineCommand.OpenDisplayTextSize
        }
        // Camera: distinguish "take/click a photo" (snaps shutter!) vs "open camera" (just opens!)
        if (hasAny(t, "take a photo", "take photo", "take photos", "click a photo", "click photo", "click picture", "capture photo", "take selfie", "snap photo", "ছবি তোলো", "ছবি তুলব")) {
            return OfflineCommand.TakePhoto
        }
        if (hasAny(t, "camera")) {
            return OfflineCommand.OpenCamera
        }
        if (hasAny(t, "open photo", "open photos", "open gallery", "show photo", "photos", "gallery", "picture", "ছবি দেখাও", "গ্যালারি")) {
            return OfflineCommand.OpenGallery
        }

        // WhatsApp Video / Voice Call (BEFORE generic open whatsapp!)
        Regex("""(?i)whatsapp\s+(video\s+)?call\s+(?:to\s+)?(.+)""").find(raw)?.let { m ->
            val isVideo = m.groupValues[1].isNotBlank()
            val target = m.groupValues[2].trim()
            if (target.isNotBlank()) return OfflineCommand.WhatsAppCall(target, isVideo)
        }
        if (hasAny(t, "video call")) {
            val target = raw
                .replace(Regex("""(?i)(make a|start|do|whatsapp|video call|to|করো|কে)"""), " ")
                .trim()
            if (target.isNotBlank()) return OfflineCommand.WhatsAppCall(target, isVideo = true)
        }

        // Bengali suffix order MUST come BEFORE English prefix patterns!
        // e.g. "রাহুলকে মেসেজ করো হ্যালো" -> "রাহুলকে message করো hello"
        Regex("""(?i)^(\S+)\s+(?:whatsapp|message)\s+(?:করো|পাঠাও|লেখো|দাও)\s+(.+)""").find(raw)?.let { m ->
            val target = m.groupValues[1].trim().removeSuffix("কে")
            val msg = m.groupValues[2].trim()
            if (target.isNotBlank() && msg.isNotBlank()) return OfflineCommand.WhatsAppSend(target, msg)
        }

        // Natural WhatsApp message sending (handles English, Banglish, AND normalized Bengali!)
        // e.g. "message Rahul hello", "send message to Rahul saying hello", "মেসেজ রাহুল হ্যালো" -> "message রাহুল hello"
        val waSendPatterns = listOf(
            Regex("""(?i)(?:send\s+)?(?:a\s+)?whatsapp\s+(?:(?:message|msg|text)\s+)?(?:to\s+)?(\S+)\s+(?:saying|that|msg|message|:|-)\s+(.+)"""),
            Regex("""(?i)(?:send\s+)?(?:a\s+)?(?:message|msg|text)\s+(?:to\s+)?(\S+)\s+(?:on\s+whatsapp\s+)?(?:saying|that|:|-)\s+(.+)"""),
            Regex("""(?i)(?:message|msg|text|whatsapp)\s+(?:to\s+)?(\S+)\s+on\s+whatsapp\s+(.+)"""),
            Regex("""(?i)(?:send\s+)?(?:a\s+)?whatsapp\s+(?:(?:message|msg|text)\s+)?(?:to\s+)?(\S+)\s+(.+)"""),
            Regex("""(?i)(?:send\s+)?(?:a\s+)?(?:message|msg|text)\s+(?:to\s+)?(\S+)\s+(.+)""")
        )
        for (regex in waSendPatterns) {
            regex.find(raw)?.let { m ->
                val target = m.groupValues[1].trim()
                val msg = m.groupValues[2].trim()
                if (target.isNotBlank() && msg.isNotBlank() &&
                    target.lowercase() !in setOf("open", "খোলো", "read", "my", "new", "me", "the", "someone", "on", "in", "করো", "পাঠাও", "লেখো", "দাও", "msg", "message", "text")
                ) {
                    return OfflineCommand.WhatsAppSend(target, msg)
                }
            }
        }

        // Open popular apps
        if (hasAny(t, "open whatsapp", "whatsapp খোলো", "whatsapp open") || t == "whatsapp") {
            return OfflineCommand.OpenApp("com.whatsapp", "WhatsApp")
        }
        if (hasAny(t, "open youtube", "youtube খোলো", "youtube open") || t == "youtube") {
            return OfflineCommand.OpenApp("com.google.android.youtube", "YouTube")
        }
        if (hasAny(t, "open maps", "google maps", "ম্যাপ খোলো")) {
            return OfflineCommand.OpenApp("com.google.android.apps.maps", "Maps")
        }
        if (hasAny(t, "calculator", "ক্যালকুলেটর")) {
            return OfflineCommand.OpenApp("com.google.android.calculator", "Calculator")
        }
        if (hasAny(t, "open settings", "settings খোলো", "settings")) {
            return OfflineCommand.OpenSettings
        }

        // Emergency call next ("not picking up", "call next")
        if (hasAny(t, "call next", "next contact", "next person", "didn't pick", "not picking", "ধরছে না", "পরের জনকে")) {
            return OfflineCommand.CallNextFamily
        }

        // Emergency / family help call
        if (hasAny(t, "call family", "help me", "emergency", "ফ্যামিলিকে call", "বাড়ি call", "হেল্প", "সাহায্য", "call করো বাড়িতে")) {
            return OfflineCommand.CallFamily
        }

        // Read incoming WhatsApp / SMS messages aloud
        if (hasAny(t, "read message", "read my message", "any message", "new message", "unread message", "message পড়ো", "message পড়ে", "কোনো message", "নতুন message")) {
            return OfflineCommand.ReadMessages
        }

        // Step-by-step Learning Mode
        if (hasAny(t, "teach me", "how to use", "learn mode", "show me how", "শিখিয়ে দাও", "শেখাও", "কীভাবে করব", "শিখতে চাই")) {
            return OfflineCommand.OpenLearning
        }

        // Phone call by name (handles "call Maa", "call Rahul", "কল মা", "কল রাহুল", "রাহুলকে কল করো"!)
        Regex("""(?i)^(?:call|phone|dial)\s+(?:to\s+)?(.+)$""").find(raw)?.let { m ->
            val target = m.groupValues[1].trim()
            if (target.isNotBlank() && target.lowercase() !in setOf("family", "home", "next", "app", "open")) {
                return OfflineCommand.CallContactByName(target)
            }
        }
        Regex("""(?i)^(\S+)\s+call\s*(?:করো|দাও)?$""").find(raw)?.let { m ->
            val target = m.groupValues[1].trim().removeSuffix("কে")
            if (target.isNotBlank() && target.lowercase() !in setOf("family", "home", "next")) {
                return OfflineCommand.CallContactByName(target)
            }
        }

        // Reminders — list
        if (hasAny(t, "show reminder", "my reminder", "medicine reminder", "রিমাইন্ডার দেখাও", "ওষুধের সময়", "কী রিমাইন্ডার")) {
            return OfflineCommand.ListReminders
        }

        // Reminders — quick add
        if (hasAny(t, "remind me", "set reminder", "reminder", "রিমাইন্ডার দাও", "মনে করিয়ে দিও", "মনে করিয়ে দাও")) {
            val parsed = parseQuickReminder(raw)
            if (parsed != null) return parsed
        }

        // Dynamic catch-all: open ANY installed app on the phone ("open Zomato", "open Swiggy", "জোমাটো খোলো")
        // Checked LAST so specific actions ("open a video", "open camera and take a photo", "open phone") win first!
        val nonAppWords = setOf(
            "a", "an", "the", "this", "that", "it", "my", "chat", "chats", "message", "messages",
            "video", "videos", "photo", "photos", "link", "page", "menu", "tab", "profile",
            "first", "second", "third", "fourth", "fifth", "last", "next", "previous", "top", "bottom",
            "one", "item", "result", "post", "song", "music", "app", "here"
        )
        Regex("""(?i)^(?:please\s+)?(?:open|launch|start)\s+(?:the\s+)?(?:app\s+)?(.+?)(?:\s+app)?$""").find(raw)?.let { m ->
            val candidate = m.groupValues[1].trim()
            val words = candidate.lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotBlank() }
            if (candidate.length in 2..32 && words.size <= 3 && words.none { it in nonAppWords }) {
                return OfflineCommand.OpenAnyApp(candidate)
            }
        }
        Regex("""(?i)^(\S+(?:\s+\S+)?)\s+(?:open|খোলো|খুলো|খোল)$""").find(raw)?.let { m ->
            val candidate = m.groupValues[1].trim()
            val words = candidate.lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotBlank() }
            if (candidate.length in 2..32 && words.none { it in nonAppWords }) {
                return OfflineCommand.OpenAnyApp(candidate)
            }
        }

        return null
    }

    private fun parseQuickReminder(raw: String): OfflineCommand.QuickAddReminder? {
        val m = TIME_REGEX.find(raw) ?: return null
        var hour = m.groupValues[1].toIntOrNull() ?: return null
        val minute = m.groupValues[2].toIntOrNull() ?: 0
        val marker = m.groupValues[3].lowercase(Locale.ROOT)
        val low = raw.lowercase(Locale.ROOT)

        when {
            marker in setOf("pm", "দুপুর", "বিকাল", "বিকেল", "সন্ধ্যা", "রাত") ||
                hasAny(low, "pm", "evening", "night", "afternoon", "রাত", "সন্ধ্যা", "বিকাল", "বিকেল") -> {
                if (hour in 1..11) hour += 12
            }
            marker in setOf("am", "সকাল") || hasAny(low, "am", "morning", "সকাল") -> {
                if (hour == 12) hour = 0
            }
        }
        if (hour !in 0..23 || minute !in 0..59) return null

        val title = when {
            hasAny(low, "medicine", "tablet", "pill", "osudh", "oshudh", "ওষুধ", "বড়ি") -> "Medicine reminder (ওষুধ খাওয়ার সময়)"
            hasAny(low, "water", "জল") -> "Drink water (জল খান)"
            hasAny(low, "doctor", "ডাক্তার") -> "Doctor appointment (ডাক্তার দেখানো)"
            else -> raw
                .replace(Regex("(?i)(remind me to|remind me|set reminder for|reminder|রিমাইন্ডার দাও|মনে করিয়ে দিও|মনে করিয়ে দাও)"), "")
                .trim()
                .ifBlank { "Daily reminder" }
                .take(48)
        }
        return OfflineCommand.QuickAddReminder(title, hour, minute)
    }

    private fun parseOrdinalVideoOrItem(t: String): Int? {
        // Generic "open a video" / "play a video" / "open any video" / "open youtube and play a video"
        if (Regex("""(?i)^(?:open\s+youtube\s+(?:and\s+)?)?(?:open|play|watch|click|tap)\s+(?:a|any|the\s+first|1st|first)\s+video(?:\s+from\s+the\s+top)?$""").matches(t) ||
            Regex("""(?i)^(?:open|play|watch|click|tap)\s+(?:the\s+)?(?:first|1st)\s+(?:one|item|chat|result|post|song)$""").matches(t)
        ) {
            return 1
        }
        val mLast = Regex("""(?i)^(?:open\s+youtube\s+(?:and\s+)?)?(?:open|play|watch|click|tap)\s+(?:the\s+)?last\s+(?:video|one|item|chat|result|post|song)(?:\s+from\s+the\s+top)?$""").matches(t)
        if (mLast) return -1

        val ordWords = mapOf(
            "first" to 1, "1st" to 1, "one" to 1,
            "second" to 2, "2nd" to 2, "two" to 2,
            "third" to 3, "3rd" to 3, "three" to 3,
            "fourth" to 4, "4th" to 4, "four" to 4,
            "fifth" to 5, "5th" to 5, "five" to 5,
            "sixth" to 6, "6th" to 6, "six" to 6,
            "seventh" to 7, "7th" to 7, "seven" to 7,
            "eighth" to 8, "8th" to 8, "eight" to 8,
            "ninth" to 9, "9th" to 9, "nine" to 9,
            "tenth" to 10, "10th" to 10, "ten" to 10
        )
        val mOrd = Regex("""(?i)(?:open|play|watch|click|tap)\s+(?:the\s+)?(\d+(?:st|nd|rd|th)?|first|second|third|fourth|fifth|sixth|seventh|eighth|ninth|tenth)\s+(?:video|one|item|chat|result|post|song)(?:\s+from\s+the\s+top)?""").find(t)
        if (mOrd != null) {
            val token = mOrd.groupValues[1].lowercase(Locale.ROOT)
            return ordWords[token] ?: token.filter { it.isDigit() }.toIntOrNull()
        }
        return null
    }

    private fun hasAny(text: String, vararg phrases: String): Boolean =
        phrases.any { text.contains(it) }
}
