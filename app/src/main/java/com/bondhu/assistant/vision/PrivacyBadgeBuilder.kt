package com.bondhu.assistant.vision

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.util.Base64
import com.bondhu.assistant.accessibility.ScreenElement
import com.bondhu.assistant.model.VaultCard
import com.bondhu.assistant.model.VaultEntry
import java.io.ByteArrayOutputStream

data class MaskedBadge(
    val rect: Rect,
    val badgeText: String,
    val isMatch: Boolean
)

data class VisionFrame(
    val packageName: String,
    val jpegBase64: String,
    val jpegBytesCount: Int,
    val markCount: Int,
    val badgeCount: Int,
    val marksLegend: String,
    val widthPx: Int,
    val heightPx: Int
)

/**
 * Pure, unit-testable Smart Labeled Placeholder Badge builder (NEVER dumb solid black boxes!).
 * Checks filled sensitive fields locally against the encrypted Vault, then paints a clear
 * green `[PHONE_1 ✓ 10 digits]` or red `[PHONE_1 ✗ EMPTY]` tag over the secret digits so:
 *   1. ZERO real secrets (phone, Aadhaar, PAN, card, CVV, password) ever reach Gemini Vision.
 *   2. Gemini Vision clearly understands which fields are already filled ✓ vs empty/wrong ✗!
 */
object PrivacyBadgeBuilder {

    private val SENSITIVE_HINTS = listOf(
        "phone", "mobile", "aadhaar", "aadhar", "uid", "pan",
        "card number", "card no", "cvv", "cvc", "expiry", "password", "passcode", "otp", "pin"
    )

    fun isSensitiveField(hint: String): Boolean {
        val low = hint.lowercase()
        return SENSITIVE_HINTS.any { low.contains(it) }
    }

    private val READ_ONLY_AADHAAR_REGEX = Regex("""\b\d{4}[ -]?\d{4}[ -]?\d{4}\b""")
    private val READ_ONLY_CARD_REGEX = Regex("""\b(?:\d[ -]?){13,19}\b""")
    private val READ_ONLY_PAN_REGEX = Regex("""\b[A-Za-z]{5}\d{4}[A-Za-z]\b""")
    private val READ_ONLY_PHONE_REGEX = Regex("""(?:\+?91[ -]?)?\b[6-9]\d{9}\b""")

    fun containsSensitiveLiteral(text: String): Boolean =
        READ_ONLY_CARD_REGEX.containsMatchIn(text) ||
            READ_ONLY_AADHAAR_REGEX.containsMatchIn(text) ||
            READ_ONLY_PAN_REGEX.containsMatchIn(text) ||
            READ_ONLY_PHONE_REGEX.containsMatchIn(text)

    /**
     * Adaptive resolution: crisp 900px / q72 on Cart, Product, Checkout & Bill screens (so tiny ₹87 vs ₹90
     * strikethrough prices stay sharp!), compact 680px / q58 on launchers & simple menus!
     */
    fun shouldUseHighResPricing(packageName: String, screenText: String): Boolean {
        val lowPkg = packageName.lowercase()
        if (lowPkg.contains("launcher") || lowPkg.contains("settings")) return false
        val low = screenText.lowercase()
        return low.contains("₹") || low.contains("rs.") || low.contains("rs ") ||
            low.contains("cart") || low.contains("checkout") || low.contains("coupon") ||
            low.contains("bill") || low.contains("mrp") || low.contains("price") ||
            low.contains("subtotal") || low.contains("delivery fee")
    }

    fun buildBadgeForElement(
        el: ScreenElement,
        vaultEntries: List<VaultEntry>,
        cards: List<VaultCard>
    ): MaskedBadge? {
        val raw = el.label
        val low = raw.lowercase()
        // v3.0 PRIVACY FIX: Mask READ-ONLY TextViews that visibly expose Aadhaar, PAN, Card, or Phone digits!
        if (!el.isEditable) {
            return when {
                READ_ONLY_CARD_REGEX.containsMatchIn(raw) -> MaskedBadge(el.bounds, "[CARD HIDDEN]", true)
                READ_ONLY_AADHAAR_REGEX.containsMatchIn(raw) -> MaskedBadge(el.bounds, "[AADHAAR HIDDEN]", true)
                READ_ONLY_PAN_REGEX.containsMatchIn(raw) -> MaskedBadge(el.bounds, "[PAN HIDDEN]", true)
                READ_ONLY_PHONE_REGEX.containsMatchIn(raw) -> MaskedBadge(el.bounds, "[PHONE HIDDEN]", true)
                else -> null
            }
        }
        if (!isSensitiveField(low)) return null

        val valueText = el.label
        val digitsOnly = valueText.filter { it.isDigit() }

        // Check Card fields first
        if (low.contains("card number") || low.contains("card no")) {
            val matched = cards.any { c ->
                val num = c.cardNumber.filter { it.isDigit() }
                num.length >= 12 && digitsOnly.contains(num.takeLast(4))
            }
            return if (matched) {
                MaskedBadge(el.bounds, "[CARD_1 ✓ •••• ${digitsOnly.takeLast(4)}]", true)
            } else {
                MaskedBadge(el.bounds, "[CARD_1 ✗ EMPTY]", false)
            }
        }
        if (low.contains("cvv") || low.contains("cvc")) {
            val hasCvv = digitsOnly.length in 3..4
            return MaskedBadge(el.bounds, if (hasCvv) "[CVV ✓]" else "[CVV ✗ EMPTY]", hasCvv)
        }
        if (low.contains("password") || low.contains("passcode") || low.contains("pin") || low.contains("otp")) {
            return MaskedBadge(el.bounds, "[SECRET HIDDEN]", true)
        }

        // Check Vault entries (Phone, Aadhaar, PAN)
        val matchedEntry = vaultEntries.firstOrNull { entry ->
            val key = entry.placeholderKey.lowercase()
            val secret = entry.secretValue.trim()
            (low.contains("phone") || low.contains("mobile")) && (entry.category == "PHONE" || key.contains("phone")) && secret.isNotBlank() ||
                (low.contains("aadhaar") || low.contains("aadhar") || low.contains("uid")) && key.contains("aadhaar") && secret.isNotBlank() ||
                low.contains("pan") && key.contains("pan") && secret.isNotBlank()
        }
        if (matchedEntry != null) {
            val secretDigits = matchedEntry.secretValue.filter { it.isDigit() }
            val ok = (secretDigits.isNotEmpty() && digitsOnly.contains(secretDigits)) ||
                (matchedEntry.secretValue.length >= 4 && valueText.contains(matchedEntry.secretValue, ignoreCase = true))
            val tag = if (ok) {
                val info = if (secretDigits.length >= 4) "${secretDigits.length} digits" else "matched"
                "[${matchedEntry.placeholderKey} ✓ $info]"
            } else if (digitsOnly.isEmpty()) {
                "[${matchedEntry.placeholderKey} ✗ EMPTY]"
            } else {
                "[${matchedEntry.placeholderKey} ✗ CHECK]"
            }
            return MaskedBadge(el.bounds, tag, ok)
        }
        return MaskedBadge(el.bounds, "[PRIVATE FIELD]", true)
    }

    /**
     * Renders Set-of-Mark numbered boxes `[1]`, `[2]`, ... AND smart labeled privacy badges
     * onto a scaled (~720px wide) copy of the screenshot, encodes to compact JPEG (~35-55 KB),
     * and IMMEDIATELY recycles intermediate bitmaps for zero leaks on 4 GB RAM phones!
     */
    fun annotateAndEncodeJpeg(
        source: Bitmap,
        screenW: Int,
        screenH: Int,
        elements: List<ScreenElement>,
        badges: List<MaskedBadge>,
        targetWidth: Int = 720,
        jpegQuality: Int = 62
    ): VisionFrame {
        val scale = if (source.width > targetWidth) targetWidth.toFloat() / source.width.toFloat() else 1f
        val outW = (source.width * scale).toInt().coerceAtLeast(1)
        val outH = (source.height * scale).toInt().coerceAtLeast(1)

        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(source, outW, outH, true)
        } else {
            source.copy(Bitmap.Config.ARGB_8888, true)
        }
        val canvas = Canvas(scaled)
        val sx = outW.toFloat() / screenW.coerceAtLeast(1).toFloat()
        val sy = outH.toFloat() / screenH.coerceAtLeast(1).toFloat()

        // 1. Paint Smart Labeled Privacy Badges OVER secret fields FIRST (zero secrets survive!)
        val bgGreen = Paint().apply { color = Color.rgb(32, 128, 64); style = Paint.Style.FILL }
        val bgRed = Paint().apply { color = Color.rgb(198, 40, 40); style = Paint.Style.FILL }
        val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = (18f * (outW / 720f)).coerceAtLeast(13f)
            typeface = Typeface.DEFAULT_BOLD
        }
        for (b in badges) {
            val l = b.rect.left * sx
            val t = b.rect.top * sy
            val r = b.rect.right * sx
            val bt = b.rect.bottom * sy
            canvas.drawRect(l, t, r, bt, if (b.isMatch) bgGreen else bgRed)
            canvas.drawText(b.badgeText, l + 6f, (t + bt) / 2f + 6f, badgeTextPaint)
        }

        // 2. Paint Set-of-Mark numbered boxes [1]..[65] with compact non-overlapping pills!
        val boxPaint = Paint().apply {
            color = Color.argb(185, 230, 81, 0) // crisp orange border
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        val pillPaint = Paint().apply {
            color = Color.argb(230, 230, 81, 0)
            style = Paint.Style.FILL
        }
        val numPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = (14f * (outW / 720f)).coerceAtLeast(11.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val legend = StringBuilder()
        val drawnPillAnchors = mutableListOf<Pair<Float, Float>>()
        var drawn = 0
        for (el in elements.take(65)) {
            val l = (el.bounds.left * sx).coerceIn(0f, outW - 2f)
            val t = (el.bounds.top * sy).coerceIn(0f, outH - 2f)
            val r = (el.bounds.right * sx).coerceIn(l + 4f, outW.toFloat())
            val bt = (el.bounds.bottom * sy).coerceIn(t + 4f, outH.toFloat())
            canvas.drawRect(l, t, r, bt, boxPaint)
            val tag = el.index.toString()
            val tw = numPaint.measureText(tag)
            // Shift pill slightly if stacked directly on top of another element's pill
            var pillX = l
            var pillY = t
            if (drawnPillAnchors.any { (ax, ay) -> kotlin.math.abs(ax - pillX) < 22f && kotlin.math.abs(ay - pillY) < 16f }) {
                pillX = (l + tw + 10f).coerceAtMost(outW - tw - 10f)
            }
            drawnPillAnchors.add(pillX to pillY)
            canvas.drawRect(pillX, pillY, pillX + tw + 8f, pillY + 18f, pillPaint)
            canvas.drawText(tag, pillX + 4f, pillY + 13.5f, numPaint)
            // FIX (v4.2): Only mask legend text when it holds a real sensitive literal OR is an editable sensitive input!
            // Never hide harmless buttons like "Mobile Recharge" or "Call Phone" as [MASKED_FIELD]!
            val shouldMaskLegend = containsSensitiveLiteral(el.label) || (el.isEditable && isSensitiveField(el.label))
            val cleanLbl = if (shouldMaskLegend) "[MASKED_FIELD]" else el.label.take(70)
            val editFlag = if (el.isEditable) " [INPUT]" else ""
            legend.append("[${el.index}] ${el.role}$editFlag \"$cleanLbl\"\n")
            drawn++
        }

        val baos = ByteArrayOutputStream(48 * 1024)
        scaled.compress(Bitmap.CompressFormat.JPEG, jpegQuality, baos)
        val bytes = baos.toByteArray()
        scaled.recycle()

        return VisionFrame(
            packageName = "",
            jpegBase64 = Base64.encodeToString(bytes, Base64.NO_WRAP),
            jpegBytesCount = bytes.size,
            markCount = drawn,
            badgeCount = badges.size,
            marksLegend = legend.toString().trim(),
            widthPx = outW,
            heightPx = outH
        )
    }
}
