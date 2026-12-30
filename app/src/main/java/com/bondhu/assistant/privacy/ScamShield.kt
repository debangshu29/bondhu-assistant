package com.bondhu.assistant.privacy

enum class ScamLevel {
    SAFE,
    SUSPICIOUS,
    SCAM
}

data class ScamCheckResult(
    val level: ScamLevel,
    val score: Int,
    val reasons: List<String>,
    val advice: String,
    val checkedByAi: Boolean = false
)

/**
 * Phase 3 Scam Protection Engine.
 * - Layer 1 (offline, instant, 0 API calls): Catches classic Indian SMS/WhatsApp/link scams
 *   (KYC, power cut, courier/customs, digital arrest, lottery/KBC, AnyDesk/remote apps, APK links).
 * - Layer 2 (AI verification via FreeAiRouter): Confirms subtle/new scam messages using ONLY
 *   PrivacyGatekeeper-scrubbed text (zero raw OTPs, bank accounts, or phone numbers sent!).
 */
object ScamShield {

    private data class Rule(val regex: Regex, val points: Int, val reason: String)

    private val RULES = listOf(
        Rule(
            Regex("""(?i)(anydesk|teamviewer|quicksupport|rustdesk|screen\s*share|remote\s*access)"""),
            55,
            "Asks to install remote screen-sharing app"
        ),
        Rule(
            Regex("""(?i)(share\s+(?:your\s+)?(?:otp|pin|cvv|password)|tell\s+(?:me\s+)?otp|send\s+otp|otp\s+দিন|পিন\s+দিন)"""),
            50,
            "Asks you to share OTP, PIN, or password"
        ),
        Rule(
            Regex("""(?i)(digital\s+arrest|cbi|narcotics|police\s+case|customs\s+held|fedex|illegal\s+parcel|drugs\s+found)"""),
            45,
            "Fake police / customs / parcel threat"
        ),
        Rule(
            Regex("""(?i)(kyc\s*(?:expired|pending|update|blocked|suspended)|account\s*(?:will\s+be\s+)?(?:blocked|suspended|closed)|pan\s*(?:card\s*)?(?:update|expired|link)|aadhaar\s*(?:blocked|suspend)|কেওয়াইসি|অ্যাকাউন্ট\s*বন্ধ)"""),
            40,
            "Fake KYC / bank / ID blocking threat"
        ),
        Rule(
            Regex("""(?i)(electricity\s*(?:will\s+be\s+)?(?:disconnected|cut)|power\s*(?:will\s+be\s+)?cut|unpaid\s+bill.*tonight|gas\s*connection.*(?:cut|disconnect)|বিদ্যুৎ\s*লাইন\s*কেটে|কারেন্ট\s*কেটে)"""),
            40,
            "Fake electricity/gas disconnection warning"
        ),
        Rule(
            Regex("""(?i)(lottery|kbc|lucky\s*draw|won\s+(?:rs|₹|inr|lakh|crore)|prize\s+money|claim\s+(?:your\s+)?reward|লটারি|পুরস্কার\s+জিতেছেন)"""),
            35,
            "Fake lottery / prize claim bait"
        ),
        Rule(
            Regex("""(?i)(\.apk\b|bit\.ly/|tinyurl\.com/|rb\.gy/|cutt\.ly/|t\.co/|https?://[^\s]*\.(?:xyz|top|click|loan|vip|buzz|gq|tk|ml)\b|https?://\d{1,3}(?:\.\d{1,3}){3})"""),
            35,
            "Suspicious shortened, APK, or unsafe link"
        ),
        Rule(
            Regex("""(?i)https?://[a-z0-9-]*(?:sbi|hdfc|icici|axis|kotak|paytm|phonepe|gpay|kyc|bill|refund|reward)[a-z0-9-]*\.(?!sbi\.co\.in|hdfcbank\.com|icicibank\.com|axisbank\.com|kotak\.com)[a-z]{2,}"""),
            45,
            "Look-alike fake bank/payment website link"
        ),
        Rule(
            Regex("""(?i)(urgent|immediately|last\s+warning|within\s+\d+\s*(?:min|hour)|today\s+(?:by\s+)?\d|act\s+now|এখনই|জরুরি|আজ\s*রাতে)"""),
            15,
            "Uses urgent pressure to rush you"
        )
    )

    fun analyzeOffline(text: String): ScamCheckResult {
        val clean = text.trim()
        if (clean.isBlank()) {
            return ScamCheckResult(ScamLevel.SAFE, 0, emptyList(), "কোনো মেসেজ লেখা হয়নি।")
        }

        var score = 0
        val reasons = mutableListOf<String>()
        for (rule in RULES) {
            if (rule.regex.containsMatchIn(clean)) {
                score += rule.points
                reasons.add(rule.reason)
            }
        }
        val capped = score.coerceIn(0, 100)
        return when {
            capped >= 45 -> ScamCheckResult(
                level = ScamLevel.SCAM,
                score = capped,
                reasons = reasons,
                advice = "সাবধান! এটি স্ক্যাম/প্রতারণা বলে মনে হচ্ছে। কোনো লিংকে ক্লিক করবেন না, টাকা পাঠাবেন না, এবং কাউকে OTP বলবেন না। প্রয়োজনে ফ্যামিলিকে জানান।"
            )
            capped >= 20 -> ScamCheckResult(
                level = ScamLevel.SUSPICIOUS,
                score = capped,
                reasons = reasons,
                advice = "এটি কিছুটা সন্দেহজনক মনে হচ্ছে। কোনো লিংকে ক্লিক করার আগে ফ্যামিলির কাউকে দেখিয়ে নিন।"
            )
            else -> ScamCheckResult(
                level = ScamLevel.SAFE,
                score = capped,
                reasons = emptyList(),
                advice = "কোনো পরিচিত স্ক্যাম চিহ্ন পাওয়া যায়নি। তবুও অচেনা লিংক বা OTP কাউকে দেবেন না।"
            )
        }
    }

    fun buildAiVerificationPrompt(sanitizedText: String): String {
        return """
            You are a cybersecurity scam checker helping elderly parents in India.
            Inspect this sanitized SMS/WhatsApp message or URL (sensitive IDs/OTPs were already redacted):
            "$sanitizedText"
            Reply with ONLY ONE single line in this exact format:
            VERDICT|SCAM|<short simple reason in Bengali or English>
            or
            VERDICT|SUSPICIOUS|<short simple reason in Bengali or English>
            or
            VERDICT|SAFE|<short simple reason in Bengali or English>
        """.trimIndent()
    }

    fun parseAiVerdict(aiReply: String, fallback: ScamCheckResult): ScamCheckResult {
        val line = aiReply.lines().firstOrNull { it.trim().startsWith("VERDICT|") }?.trim()
            ?: return fallback
        val parts = line.split("|", limit = 3)
        val levelStr = parts.getOrNull(1)?.trim()?.uppercase().orEmpty()
        val reason = parts.getOrNull(2)?.trim().orEmpty()
        val level = when (levelStr) {
            "SCAM" -> ScamLevel.SCAM
            "SUSPICIOUS" -> ScamLevel.SUSPICIOUS
            "SAFE" -> ScamLevel.SAFE
            else -> return fallback
        }
        val advice = when (level) {
            ScamLevel.SCAM -> "সাবধান! AI যাচাই করে এটি স্ক্যাম বলে জানিয়েছে: $reason। কোনো লিংকে ক্লিক করবেন না বা OTP দেবেন না।"
            ScamLevel.SUSPICIOUS -> "সতর্ক থাকুন! এটি সন্দেহজনক: $reason। কাজ করার আগে ফ্যামিলিকে জিজ্ঞেস করুন।"
            ScamLevel.SAFE -> "AI যাচাইয়ে এটি নিরাপদ মনে হয়েছে: $reason।"
        }
        val reasons = if (reason.isNotBlank()) (listOf(reason) + fallback.reasons).distinct() else fallback.reasons
        return ScamCheckResult(
            level = level,
            score = when (level) {
                ScamLevel.SCAM -> maxOf(fallback.score, 85)
                ScamLevel.SUSPICIOUS -> maxOf(fallback.score, 45)
                ScamLevel.SAFE -> minOf(fallback.score, 15)
            },
            reasons = reasons,
            advice = advice,
            checkedByAi = true
        )
    }
}
