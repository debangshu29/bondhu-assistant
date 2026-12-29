package com.bondhu.assistant.actions

enum class ConfirmChoice {
    YES,
    NO,
    UNKNOWN
}

/**
 * Matches YES / NO naturally in Bengali, English, and Banglish — including common
 * SpeechRecognizer variations like "হাঁ", "হা", "haa", "accha", "ji", "naa", "thak".
 */
object BilingualConfirm {

    private val YES_WORDS = setOf(
        "yes", "yeah", "yep", "yup", "ok", "okay", "sure", "confirm", "do it", "go ahead", "please",
        "হ্যাঁ", "হ্যা", "হাঁ", "হা", "হ্যাঁ করো", "হ্যাঁ দাও", "হ্যাঁ পাঠাও", "হ্যাঁ খোলো",
        "জি", "জী", "আচ্ছা", "ঠিক আছে", "অবশ্যই", "করো", "করে দাও", "পাঠাও", "খোলো", "চালাও",
        "ha", "haa", "han", "hyan", "ji", "accha", "acha", "thik ache", "koro", "kholo", "pathao"
    )

    private val NO_WORDS = setOf(
        "no", "nope", "nah", "cancel", "stop", "don't", "dont", "never mind", "skip",
        "না", "নাহ", "না না", "থাক", "না থাক", "বাদ দাও", "বন্ধ করো", "থামো", "দরকার নেই", "লাগবে না", "কোরো না",
        "na", "naa", "naah", "thak", "bad dao", "bondho koro", "lagbe na"
    )

    fun parse(rawText: String, englishTranslation: String? = null): ConfirmChoice {
        val check = { s: String ->
            val clean = s.trim()
                .lowercase()
                .replace(Regex("[।,?!.]+"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            val tokens = clean.split(" ").filter { it.isNotBlank() }
            when {
                clean.isBlank() -> ConfirmChoice.UNKNOWN
                NO_WORDS.contains(clean) -> ConfirmChoice.NO
                YES_WORDS.contains(clean) -> ConfirmChoice.YES
                tokens.any { it in setOf("না", "নাহ", "no", "nope", "cancel", "stop", "থাক", "বাদ") } -> ConfirmChoice.NO
                tokens.any { it in setOf("হ্যাঁ", "হ্যা", "হাঁ", "হা", "yes", "yeah", "yep", "ok", "okay", "sure", "জি", "জী", "আচ্ছা", "ha", "haa", "ji") } -> ConfirmChoice.YES
                else -> ConfirmChoice.UNKNOWN
            }
        }
        val first = check(rawText)
        if (first != ConfirmChoice.UNKNOWN) return first
        if (!englishTranslation.isNullOrBlank()) return check(englishTranslation)
        return ConfirmChoice.UNKNOWN
    }
}
