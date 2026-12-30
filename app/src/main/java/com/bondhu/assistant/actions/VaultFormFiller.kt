package com.bondhu.assistant.actions

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.bondhu.assistant.accessibility.ScreenElement
import com.bondhu.assistant.model.VaultEntry

data class PlannedFieldFill(
    val elementIndex: Int,
    val fieldLabel: String,
    val safeMask: String,
    val secretValue: String
)

/**
 * Phase 3 Safe Offline Vault Form-Filler.
 * - Matches editable form fields on ANY allowed (non-banking, non-payment) screen
 *   strictly ON-DEVICE against encrypted Vault entries (never sends Vault values to AI!)
 * - Skips card/CVV/PIN/OTP/password boxes (reserved strictly for Phase 4's dedicated payment engine!)
 * - Includes `maskSensitiveRects(...)` to automatically paint black privacy boxes over sensitive
 *   fields on any allowed-app screenshot before inspection.
 */
object VaultFormFiller {

    private val FORBIDDEN_FIELD_HINTS = listOf(
        "password", "passcode", "cvv", "cvc", "pin", "mpin", "upi",
        "card number", "card no", "expiry", "otp", "verification code", "secret"
    )

    fun isForbiddenPaymentOrPasswordField(hint: String): Boolean {
        val low = hint.lowercase()
        return FORBIDDEN_FIELD_HINTS.any { low.contains(it) }
    }

    fun matchFieldToVaultEntry(fieldHint: String, entries: List<VaultEntry>): VaultEntry? {
        val low = fieldHint.trim().lowercase()
        if (low.isBlank() || isForbiddenPaymentOrPasswordField(low)) return null

        val active = entries.filter { it.secretValue.isNotBlank() }
        if (active.isEmpty()) return null

        return when {
            low.contains("email") || low.contains("e-mail") || low.contains("ইমেইল") ->
                active.firstOrNull { it.category == "EMAIL" }
            low.contains("aadhaar") || low.contains("aadhar") || low.contains("uid") || low.contains("আধার") ->
                active.firstOrNull { it.placeholderKey.contains("AADHAAR", ignoreCase = true) || it.label.contains("aadhaar", ignoreCase = true) || it.label.contains("aadhar", ignoreCase = true) }
            low.contains("pan") && (low.contains("card") || low.contains("number") || low.contains("no") || low == "pan") ->
                active.firstOrNull { it.placeholderKey.contains("PAN", ignoreCase = true) || it.label.contains("pan", ignoreCase = true) }
            low.contains("phone") || low.contains("mobile") || low.contains("contact number") || low.contains("ফোন") || low.contains("মোবাইল") ->
                active.firstOrNull { it.category == "PHONE" }
            low.contains("address 2") || low.contains("line 2") || low.contains("landmark") || low.contains("apt") || low.contains("flat") ->
                active.firstOrNull { it.placeholderKey == "ADDRESS_2" }
                    ?: active.firstOrNull { it.category == "ADDRESS" }
            low.contains("address") || low.contains("street") || low.contains("ঠিকানা") ->
                active.firstOrNull { it.placeholderKey == "ADDRESS_1" }
                    ?: active.firstOrNull { it.category == "ADDRESS" }
            low.contains("full name") || low.contains("your name") || low.contains("applicant") || low.contains("patient name") || low == "name" || low.contains("নাম") ->
                active.firstOrNull { it.category == "NAME" || it.placeholderKey.contains("NAME", ignoreCase = true) }
            else -> null
        }
    }

    /** Safe label read aloud before Yes/No confirmation — NEVER reveals raw Aadhaar, PAN, or full phone! */
    fun maskValueForSpeech(entry: VaultEntry): String {
        val raw = entry.secretValue.trim()
        val tail = if (raw.length >= 4) raw.takeLast(4) else ""
        return when {
            entry.placeholderKey.contains("AADHAAR", ignoreCase = true) -> "${entry.label} (ending $tail)"
            entry.placeholderKey.contains("PAN", ignoreCase = true) -> "${entry.label} (ending $tail)"
            entry.category == "PHONE" -> "${entry.label} (ending $tail)"
            else -> entry.label
        }
    }

    fun planFormFill(elements: List<ScreenElement>, entries: List<VaultEntry>): List<PlannedFieldFill> {
        val plan = mutableListOf<PlannedFieldFill>()
        for (el in elements) {
            if (!el.isEditable) continue
            val matched = matchFieldToVaultEntry(el.label, entries) ?: continue
            plan.add(
                PlannedFieldFill(
                    elementIndex = el.index,
                    fieldLabel = el.label.take(36),
                    safeMask = maskValueForSpeech(matched),
                    secretValue = matched.secretValue
                )
            )
        }
        return plan
    }

    /** Draws solid black privacy boxes over sensitive field bounds on an allowed-app screenshot bitmap. */
    fun maskSensitiveRects(source: Bitmap, sensitiveRects: List<Rect>): Bitmap {
        val copy = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(copy)
        val paint = Paint().apply {
            color = Color.BLACK
            style = Paint.Style.FILL
        }
        for (r in sensitiveRects) {
            if (!r.isEmpty) canvas.drawRect(r, paint)
        }
        return copy
    }
}
