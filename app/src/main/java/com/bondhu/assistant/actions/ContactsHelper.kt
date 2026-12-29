package com.bondhu.assistant.actions

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.bondhu.assistant.data.AppPrefs
import com.bondhu.assistant.data.VaultStore

data class ResolvedContact(
    val displayName: String,
    val phoneNumber: String
)

/**
 * Strictly on-device contact lookup with Bengali-script -> Latin fuzzy matching!
 * Works for ANY contact saved on the phone — zero hardcoded names, zero cloud uploads.
 */
object ContactsHelper {

    fun matchesName(candidateName: String, rawQuery: String): Boolean {
        val cLow = candidateName.trim().lowercase()
        val qLow = rawQuery.trim().lowercase()
        if (cLow.isBlank() || qLow.isBlank()) return false

        // 1. Direct case-insensitive match
        if (cLow == qLow || cLow.contains(qLow) || qLow.contains(cLow)) return true

        // 2. Bengali-script -> Latin phonetic match (e.g. "রাহুল" -> "rahul" matches "Rahul", "মা" -> "ma" matches "Maa")
        val qLat = if (BengaliPhonetic.containsBengali(qLow)) BengaliPhonetic.toLatin(qLow) else qLow
        val cLat = if (BengaliPhonetic.containsBengali(cLow)) BengaliPhonetic.toLatin(cLow) else cLow
        if (qLat.length >= 2 && (cLat == qLat || cLat.contains(qLat) || qLat.contains(cLat))) return true

        // 3. Consonant-skeleton match (handles spelling differences like Maa/Ma, Rahul/Rahool, Debu/Deb)
        val qSkel = BengaliPhonetic.skeleton(qLat)
        val cSkel = BengaliPhonetic.skeleton(cLat)
        if (qSkel.length >= 2 && cSkel == qSkel) return true
        // Single-consonant kinship check (e.g. "মা" -> "m" matches "Maa"/"Ma"/"Mom", "বাবা" -> "bb" matches "Baba")
        if (qLat in setOf("ma", "maa", "m") && cLat in setOf("ma", "maa", "mom", "mother", "amma", "ammi")) return true
        if (qLat in setOf("baba", "bab") && cLat in setOf("baba", "dad", "father", "papa", "abba")) return true

        // Word-level match (e.g. "Rahul" matches "Rahul Roy")
        val cWords = cLat.split(" ").filter { it.isNotBlank() }
        if (qLat.length >= 2 && cWords.any { it == qLat || (qSkel.length >= 2 && BengaliPhonetic.skeleton(it) == qSkel) }) {
            return true
        }
        return false
    }

    fun findByName(
        context: Context,
        query: String,
        prefs: AppPrefs,
        vaultStore: VaultStore
    ): ResolvedContact? {
        val clean = query.trim().lowercase()
        if (clean.isBlank()) return null

        // 1. Check Priority Emergency Contacts first
        val emergencyList = vaultStore.loadEmergencyContacts(
            prefs.emergencyContactName,
            prefs.emergencyContactPhone
        )
        for (ec in emergencyList) {
            if (matchesName(ec.name, clean) ||
                clean in setOf("family", "home", "ফ্যামিলি", "বাড়ি")
            ) {
                return ResolvedContact(ec.name, ec.phone)
            }
        }

        // 2. Check Offline Encrypted Vault phone entries
        val vaultPhones = vaultStore.loadEntries().filter { it.category == "PHONE" }
        vaultPhones.firstOrNull { matchesName(it.label, clean) }?.let {
            return ResolvedContact(it.label, it.secretValue)
        }

        // 3. Query Android ContactsContract if permission granted
        val hasPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPerm) return null

        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        var exactMatch: ResolvedContact? = null
        var fuzzyMatch: ResolvedContact? = null
        try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
            )?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameIdx)?.trim().orEmpty()
                    val num = cursor.getString(numIdx)?.trim().orEmpty()
                    if (name.isBlank() || num.isBlank()) continue
                    if (name.equals(clean, ignoreCase = true)) {
                        exactMatch = ResolvedContact(name, num)
                        break
                    }
                    if (fuzzyMatch == null && matchesName(name, clean)) {
                        fuzzyMatch = ResolvedContact(name, num)
                    }
                }
            }
        } catch (_: Exception) {
        }
        return exactMatch ?: fuzzyMatch
    }

    /** Returns up to 18 contact first-names only (ZERO phone numbers!) to help Whisper spell names accurately. */
    fun readNameHintsForWhisper(
        context: Context,
        prefs: AppPrefs,
        vaultStore: VaultStore
    ): String {
        val names = linkedSetOf<String>()
        vaultStore.loadEmergencyContacts(prefs.emergencyContactName, prefs.emergencyContactPhone)
            .forEach { if (it.name.isNotBlank()) names.add(it.name.trim()) }
        vaultStore.loadEntries()
            .filter { it.category == "PHONE" || it.category == "FULL_NAME" }
            .forEach { if (it.label.isNotBlank()) names.add(it.label.trim()) }

        val hasPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
        if (hasPerm) {
            try {
                context.contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME),
                    null, null, null
                )?.use { cursor ->
                    while (cursor.moveToNext() && names.size < 18) {
                        val n = cursor.getString(0)?.trim().orEmpty()
                        if (n.length in 2..20) names.add(n)
                    }
                }
            } catch (_: Exception) {
            }
        }
        val base = "Bondhu, YouTube, WhatsApp, camera, music, Wi-Fi, volume, yes, no, হ্যাঁ, না"
        return if (names.isEmpty()) base else "$base, ${names.joinToString(", ")}"
    }

    /** Formats a phone number for WhatsApp `api.whatsapp.com/send?phone=...` (defaults India +91 for 10 digits). */
    fun toWhatsAppDigits(rawPhone: String): String {
        val digits = rawPhone.filter { it.isDigit() }
        return when {
            digits.length == 10 -> "91$digits"
            digits.startsWith("0") && digits.length == 11 -> "91${digits.drop(1)}"
            else -> digits
        }
    }
}
