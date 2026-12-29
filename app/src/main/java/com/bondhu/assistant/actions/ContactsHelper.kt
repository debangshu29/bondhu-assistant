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
 * Strictly on-device contact lookup.
 * Contact names and phone numbers are NEVER uploaded to any AI server.
 */
object ContactsHelper {

    fun findByName(
        context: Context,
        query: String,
        prefs: AppPrefs,
        vaultStore: VaultStore
    ): ResolvedContact? {
        val clean = query.trim().lowercase()
        if (clean.isBlank()) return null

        // 1. Check Emergency Family Contact first
        val emName = prefs.emergencyContactName.trim()
        val emPhone = prefs.emergencyContactPhone.trim()
        if (emPhone.isNotBlank() && (
                emName.lowercase().contains(clean) ||
                    clean.contains(emName.lowercase()) ||
                    clean in setOf("family", "home", "ফ্যামিলি", "বাড়ি")
                )
        ) {
            return ResolvedContact(emName.ifBlank { "Family" }, emPhone)
        }

        // 2. Check Offline Encrypted Vault phone entries
        val vaultPhones = vaultStore.loadEntries().filter { it.category == "PHONE" }
        vaultPhones.firstOrNull {
            it.label.lowercase().contains(clean) || clean.contains(it.label.lowercase())
        }?.let {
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
        var bestMatch: ResolvedContact? = null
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
                    val nLow = name.lowercase()
                    if (nLow == clean) return ResolvedContact(name, num)
                    if (bestMatch == null && (nLow.contains(clean) || clean.contains(nLow))) {
                        bestMatch = ResolvedContact(name, num)
                    }
                }
            }
        } catch (_: Exception) {
        }
        return bestMatch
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
