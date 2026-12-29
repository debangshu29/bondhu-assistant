package com.bondhu.assistant.actions

/**
 * Lightweight, zero-dependency Bengali-script -> Latin phonetic helper.
 * Lets offline commands and contact matching work for ANY name (not hardcoded!),
 * even when Android speech recognition transcribes spoken English/Banglish in Bengali script
 * (e.g. "কল রাহুল" -> "kal rahul" matches "Rahul", "মেসেজ দিদি" -> matches "Didi").
 */
object BengaliPhonetic {

    private val INDEPENDENT_VOWELS = mapOf(
        'অ' to "o", 'আ' to "a", 'ই' to "i", 'ঈ' to "i",
        'উ' to "u", 'ঊ' to "u", 'ঋ' to "ri", 'এ' to "e",
        'ঐ' to "oi", 'ও' to "o", 'ঔ' to "ou"
    )

    private val VOWEL_SIGNS = mapOf(
        'া' to "a", 'ি' to "i", 'ী' to "i", 'ু' to "u", 'ূ' to "u",
        'ৃ' to "ri", 'ে' to "e", 'ৈ' to "oi", 'ো' to "o", 'ৌ' to "ou"
    )

    private val CONSONANTS = mapOf(
        'ক' to "k", 'খ' to "kh", 'গ' to "g", 'ঘ' to "gh", 'ঙ' to "ng",
        'চ' to "ch", 'ছ' to "chh", 'জ' to "j", 'ঝ' to "jh", 'ঞ' to "n",
        'ট' to "t", 'ঠ' to "th", 'ড' to "d", 'ঢ' to "dh", 'ণ' to "n",
        'ত' to "t", 'থ' to "th", 'দ' to "d", 'ধ' to "dh", 'ন' to "n",
        'প' to "p", 'ফ' to "f", 'ব' to "b", 'ভ' to "bh", 'ম' to "m",
        'য' to "j", 'র' to "r", 'ল' to "l", 'শ' to "sh", 'ষ' to "sh",
        'স' to "s", 'হ' to "h", 'ড়' to "r", 'ঢ়' to "rh", 'য়' to "y",
        'ৎ' to "t", 'ং' to "ng", 'ঃ' to "", 'ঁ' to ""
    )

    fun containsBengali(text: String): Boolean =
        text.any { it in '\u0980'..'\u09FF' }

    /** Transliterates Bengali script roughly into lowercase Latin letters for fuzzy matching. */
    fun toLatin(text: String): String {
        // Normalize decomposed nukta forms (e.g. ড + \u09BC -> ড়) before char loop
        val clean = text
            .replace("\u09A1\u09BC", "\u09DC")
            .replace("\u09A2\u09BC", "\u09DD")
            .replace("\u09AF\u09BC", "\u09DF")
        val sb = StringBuilder(clean.length * 2)
        var i = 0
        while (i < clean.length) {
            val ch = clean[i]
            when {
                ch == '্' -> { /* virama suppresses inherent vowel */ }
                INDEPENDENT_VOWELS.containsKey(ch) -> sb.append(INDEPENDENT_VOWELS.getValue(ch))
                CONSONANTS.containsKey(ch) -> {
                    sb.append(CONSONANTS.getValue(ch))
                    val next = clean.getOrNull(i + 1)
                    when {
                        next != null && VOWEL_SIGNS.containsKey(next) -> {
                            sb.append(VOWEL_SIGNS.getValue(next))
                            i++
                        }
                        next == '্' -> {
                            // Handle ya-phala (e.g. ন্যা -> nya, ম্যা -> mya, ক্যা -> kya)
                            val afterVirama = clean.getOrNull(i + 2)
                            if (afterVirama == 'য') {
                                sb.append('y')
                                i += 2
                            } else {
                                i++
                            }
                        }
                        next != null && (CONSONANTS.containsKey(next) || INDEPENDENT_VOWELS.containsKey(next)) -> {
                            sb.append('a')
                        }
                    }
                }
                VOWEL_SIGNS.containsKey(ch) -> sb.append(VOWEL_SIGNS.getValue(ch))
                ch == '।' -> sb.append(' ')
                else -> sb.append(ch.lowercaseChar())
            }
            i++
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    /** Consonant-skeleton fingerprint (keeps repeated letters like Baba/Dada/Didi/Ananya distinct!). */
    fun skeleton(latinOrRaw: String): String {
        val lat = if (containsBengali(latinOrRaw)) toLatin(latinOrRaw) else latinOrRaw.lowercase()
        return lat
            .replace("ph", "f")
            .replace("bh", "b")
            .replace("kh", "k")
            .replace("gh", "g")
            .replace("th", "t")
            .replace("dh", "d")
            .replace("sh", "s")
            .replace("ee", "i")
            .replace("oo", "u")
            .replace(Regex("[aeiouhyw]"), "")
            .replace(Regex("[^a-z0-9]"), "")
    }

    /** Common Bengali-script English command words normalized back to English for matching. */
    fun normalizeBengaliCommands(raw: String): String {
        var s = raw
            .replace("\u09A1\u09BC", "\u09DC")
            .replace("\u09A2\u09BC", "\u09DD")
            .replace("\u09AF\u09BC", "\u09DF")
        val replacements = listOf(
            "ওপেন" to "open",
            "ফোন" to "phone",
            "কল" to "call",
            "ডায়াল" to "dial",
            "ডায়াল" to "dial",
            "মেসেজ" to "message",
            "ম্যাসেজ" to "message",
            "হোয়াটসঅ্যাপ" to "whatsapp",
            "হোয়াটসঅ্যাপ" to "whatsapp",
            "হোয়াটস্যাপ" to "whatsapp",
            "হোয়াটস্যাপ" to "whatsapp",
            "ইউটিউব" to "youtube",
            "অ্যান্ড" to "and",
            "এন্ড" to "and",
            "প্লে" to "play",
            "মিউজিক" to "music",
            "সং" to "song",
            "গান" to "song",
            "সার্চ" to "search",
            "ভিডিও" to "video",
            "সেন্ড" to "send",
            "ভলিউম" to "volume",
            "সাউন্ড" to "sound",
            "ওয়াইফাই" to "wifi",
            "ওয়াইফাই" to "wifi",
            "ক্যামেরা" to "camera",
            "গ্যালারি" to "gallery",
            "ফটো" to "photos",
            "সেটিংস" to "settings",
            "ক্যালকুলেটর" to "calculator",
            "হ্যালো" to "hello",
            "হাই" to "hi",
            "ওটিপি" to "otp",
            "ফিল" to "fill",
            "এন্টার" to "enter"
        )
        for ((bn, en) in replacements) {
            s = s.replace(bn, en)
        }
        return s
    }

    /**
     * Repairs common Whisper / STT phonetic slips in Indian English & Banglish commands
     * without hardcoding any contact names!
     * Examples:
     *   "kolna" -> "call na" (then ContactsHelper phonetic 1-edit match resolves "Maa"/"Ma"!)
     *   "kal rahul" -> "call rahul"
     *   "kholo utube plai bgmi" -> "open youtube play bgmi"
     *   "watsap msg priya hello" -> "whatsapp message priya hello"
     */
    fun normalizePhoneticEnglish(raw: String): String {
        var s = raw.trim().replace(Regex("\\s+"), " ")
        // Fix multi-word splits first
        s = s
            .replace(Regex("(?i)\\bu\\s+tube\\b"), "youtube")
            .replace(Regex("(?i)\\byou\\s+tube\\b"), "youtube")
            .replace(Regex("(?i)\\bwhats\\s+app\\b"), "whatsapp")
            .replace(Regex("(?i)\\bwi\\s+fi\\b"), "wifi")
            .replace(Regex("(?i)\\bwi-fi\\b"), "wifi")

        // Fix single-word phonetic command variants (word boundaries keep contact names safe!)
        val wordFixes = listOf(
            Regex("(?i)\\b(?:kol|kal|koll|kall|caul|caal|corl|kawl|cawl)\\b") to "call",
            Regex("(?i)\\b(?:opan|opin|opn|kholo|khulo|khol)\\b") to "open",
            Regex("(?i)\\b(?:utube|youtub|yutube|youtoob|utub)\\b") to "youtube",
            Regex("(?i)\\b(?:watsap|whatsap|wattsapp|whtsapp|whasapp)\\b") to "whatsapp",
            Regex("(?i)\\b(?:camra|kamra|cemera|kamarah)\\b") to "camera",
            Regex("(?i)\\b(?:galari|galery|gellary|gallary)\\b") to "gallery",
            Regex("(?i)\\b(?:massege|meseg|masage|messege|mesage|messge)\\b") to "message",
            Regex("(?i)\\b(?:plai|paly|plei|chalao|chala|bajao)\\b") to "play",
            Regex("(?i)\\b(?:volum|volium|bolume|awaj)\\b") to "volume",
            Regex("(?i)\\b(?:waifi|waify|wifii)\\b") to "wifi"
        )
        for ((regex, replacement) in wordFixes) {
            s = s.replace(regex, replacement)
        }

        // Handle fused single-token call commands like "kolna", "kalma", "callmaa"
        // (e.g. Whisper hears "call maa" as one word "kolna"!)
        val fusedCall = Regex("(?i)^(?:call|kol|kal|koll|kall)([a-z]{2,14})$").matchEntire(s)
        if (fusedCall != null) {
            val rest = fusedCall.groupValues[1]
            // Avoid breaking real English words like "called", "caller", "calling"
            if (rest.lowercase() !in setOf("ed", "er", "ing", "s", "back", "me", "in")) {
                s = "call $rest"
            }
        }
        return s.replace(Regex("\\s+"), " ").trim()
    }

    /** Small exact Levenshtein edit distance (used for gentle phonetic contact matching). */
    fun editDistance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(
                    curr[j - 1] + 1,
                    prev[j] + 1,
                    prev[j - 1] + cost
                )
            }
            for (j in 0..b.length) prev[j] = curr[j]
        }
        return prev[b.length]
    }
}
