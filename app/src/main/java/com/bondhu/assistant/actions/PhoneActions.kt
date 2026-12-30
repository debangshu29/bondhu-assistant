package com.bondhu.assistant.actions

import android.Manifest
import android.app.SearchManager
import android.content.Context
import android.util.Log
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.bondhu.assistant.accessibility.BondhuAccessibilityService
import com.bondhu.assistant.accessibility.PendingGoalType
import java.net.URLEncoder

/**
 * Instant, zero-RAM, 100% offline phone helper actions.
 * Uses ACTION_CALL for direct calling (when CALL_PHONE permission is granted),
 * falling back cleanly to ACTION_DIAL if denied.
 */
object PhoneActions {

    fun adjustVolume(context: Context, direction: Int): String {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
        audio.adjustStreamVolume(AudioManager.STREAM_RING, direction, 0)
        return when (direction) {
            AudioManager.ADJUST_RAISE -> "Volume বাড়িয়ে দিয়েছি। (Turned volume up.)"
            AudioManager.ADJUST_LOWER -> "Volume কমিয়ে দিয়েছি। (Turned volume down.)"
            AudioManager.ADJUST_MUTE -> "Phone mute করে দিয়েছি। (Muted phone.)"
            AudioManager.ADJUST_UNMUTE -> "Sound আবার চালু করেছি। (Sound is back on.)"
            else -> "Volume ঠিক করেছি।"
        }
    }

    fun openWifiPanel(context: Context): String {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
        } else {
            Intent(Settings.ACTION_WIFI_SETTINGS)
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            "Wi-Fi settings খুলে দিয়েছি। এখান থেকে চালু বা বন্ধ করতে পারবেন।"
        } catch (e: Exception) {
            Log.w("BondhuPhone", "openWifiPanel failed: ${e.javaClass.simpleName}")
            openSettings(context)
        }
    }

    fun openDisplaySettings(context: Context): String {
        return try {
            context.startActivity(
                Intent(Settings.ACTION_DISPLAY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            "Display ও text size settings খুলে দিয়েছি।"
        } catch (e: Exception) {
            Log.w("BondhuPhone", "openWifiPanel failed: ${e.javaClass.simpleName}")
            openSettings(context)
        }
    }

    fun openSettings(context: Context): String {
        return try {
            context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Settings খুলে দিয়েছি।"
        } catch (e: Exception) {
            Log.w("BondhuPhone", "openSettings failed: ${e.javaClass.simpleName}")
            "Settings খুলতে পারিনি।"
        }
    }

    fun openGallery(context: Context): String {
        val candidates = listOf(
            "com.google.android.apps.photos",
            "com.sec.android.gallery3d",
            "com.miui.gallery"
        )
        for (pkg in candidates) {
            val launch = context.packageManager.getLaunchIntentForPackage(pkg)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launch)
                return "আপনার ফটোগুলি খুলে দিয়েছি।"
            }
        }
        return try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW).apply {
                    type = "image/*"
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
            "আপনার ফটোগুলি খুলে দিয়েছি।"
        } catch (e: Exception) {
            Log.w("BondhuPhone", "openGallery failed: ${e.javaClass.simpleName}")
            "গ্যালারি অ্যাপটি খুঁজে পাইনি।"
        }
    }

    fun openCamera(context: Context): String {
        return try {
            context.startActivity(
                Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            "Camera খুলে দিয়েছি।"
        } catch (e: Exception) {
            Log.w("BondhuPhone", "openCamera failed: ${e.javaClass.simpleName}")
            "Camera খুলতে পারিনি।"
        }
    }

    /**
     * Opens Camera (if not already open) AND presses the shutter button via Accessibility Service!
     */
    fun takePhoto(context: Context): String {
        val svc = BondhuAccessibilityService.instance
        val activePkg = svc?.getActiveAppPackage().orEmpty()
        if (svc != null && BondhuAccessibilityService.isCameraPackage(activePkg)) {
            val ok = svc.clickShutterOnCurrentCamera()
            return if (ok) {
                "ছবি তুলে দিয়েছি! (Photo clicked!)"
            } else {
                "Camera খোলা আছে, কিন্তু shutter বাটনটি খুঁজে পাইনি — দয়া করে নিচের গোল বাটনে ট্যাপ করুন।"
            }
        }
        if (BondhuAccessibilityService.isEnabled(context)) {
            BondhuAccessibilityService.armGoal(
                type = PendingGoalType.CAMERA_TAKE_PHOTO,
                timeoutMs = 15_000L,
                delayMs = 1_800L
            )
            openCamera(context)
            return "Camera খুলে ছবি তুলে দিচ্ছি।"
        }
        openCamera(context)
        return "Camera খুলে দিয়েছি। নিজে ছবি তুলতে Auto-Tap Helper চালু করুন (Accessibility → Bondhu)।"
    }

    fun openAppByPackage(context: Context, packageName: String, friendlyName: String): String {
        val launch = context.packageManager.getLaunchIntentForPackage(packageName)
        return if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launch)
            "$friendlyName খুলে দিয়েছি।"
        } else {
            "$friendlyName এই ফোনে ইনস্টল করা নেই।"
        }
    }

    /**
     * Dynamically searches ALL launchable apps installed on the phone (Zomato, Swiggy, Uber,
     * Instagram, Chrome, Spotify, IRCTC, etc. — ZERO hardcoded package list!).
     * Uses exact -> startsWith -> contains -> phonetic skeleton / 1-edit matching.
     */
    fun openAnyInstalledApp(context: Context, rawQuery: String): String {
        val clean = rawQuery.trim()
        if (clean.isBlank()) return "কোন অ্যাপটি খুলব?"
        val qLow = clean.lowercase()
        val qLat = if (BengaliPhonetic.containsBengali(qLow)) BengaliPhonetic.toLatin(qLow) else qLow
        val qSkel = BengaliPhonetic.skeleton(qLat)

        val pm = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val apps = try {
            pm.queryIntentActivities(launcherIntent, 0)
        } catch (e: Exception) {
            Log.w("BondhuPhone", "openAnyInstalledApp scan failed: ${e.javaClass.simpleName}")
            return "অ্যাপ লিস্ট পড়তে পারিনি।"
        }

        var bestPkg: String? = null
        var bestLabel = ""
        var bestScore = Int.MAX_VALUE

        for (ri in apps) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == context.packageName) continue
            val label = ri.loadLabel(pm)?.toString()?.trim().orEmpty()
            if (label.isBlank()) continue
            val lLow = label.lowercase()
            val lSkel = BengaliPhonetic.skeleton(lLow)

            val score = when {
                lLow == qLow || lLow == qLat -> 0
                lLow.startsWith(qLow) || (qLat.length >= 2 && lLow.startsWith(qLat)) -> 1
                lLow.contains(qLow) || (qLat.length >= 3 && lLow.contains(qLat)) -> 2
                qSkel.length >= 3 && lSkel == qSkel -> 3
                qSkel.length >= 3 && lSkel.startsWith(qSkel) -> 4
                qLat.length >= 4 && lLow.length >= 4 && BengaliPhonetic.editDistance(lLow, qLat) <= 1 -> 5
                qLat.length >= 5 && lLow.split(" ").any { it.length >= 4 && BengaliPhonetic.editDistance(it, qLat) <= 1 } -> 6
                else -> Int.MAX_VALUE
            }
            if (score < bestScore) {
                bestScore = score
                bestPkg = pkg
                bestLabel = label
                if (score == 0) break
            }
        }

        return if (bestPkg != null) {
            openAppByPackage(context, bestPkg, bestLabel)
        } else {
            "'$clean' অ্যাপটি এই ফোনে খুঁজে পাইনি।"
        }
    }

    fun openPhoneApp(context: Context): String {
        return try {
            val intent = Intent(Intent.ACTION_DIAL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            "Phone অ্যাপটি খুলে দিয়েছি।"
        } catch (e: Exception) {
            Log.w("BondhuPhone", "openDialer failed: ${e.javaClass.simpleName}")
            "Phone অ্যাপ খুলতে পারিনি।"
        }
    }

    /**
     * Searches & auto-plays a song/video directly inside YouTube!
     * 1. Tries Android's official `INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH` (auto-plays top video natively!).
     * 2. Also arms BondhuAccessibilityService `YT_PLAY_FIRST` with a 1.4s load delay so even if YouTube
     *    opens the search-results list, Bondhu automatically taps the first real video card!
     */
    fun playOnYouTube(context: Context, query: String): String {
        val clean = query.trim().ifBlank { "music" }
        val helperOn = BondhuAccessibilityService.isEnabled(context)
        val hasYouTube = context.packageManager.getLaunchIntentForPackage("com.google.android.youtube") != null
        if (helperOn) {
            BondhuAccessibilityService.armGoal(
                type = PendingGoalType.YT_PLAY_FIRST,
                payload = clean,
                timeoutMs = 20_000L,
                delayMs = 1_400L
            )
        }

        // Strategy 1: Native YouTube search-and-play intent (auto-plays directly on supported YouTube versions!)
        if (hasYouTube) {
            try {
                val playIntent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                    setPackage("com.google.android.youtube")
                    putExtra(SearchManager.QUERY, clean)
                    putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(playIntent)
                return if (helperOn) {
                    "YouTube-এ '$clean' খুঁজে চালাচ্ছি।"
                } else {
                    "YouTube-এ '$clean' চালিয়ে দিয়েছি। যদি সার্চ লিস্ট দেখায়, প্রথম ভিডিওতে ট্যাপ করুন (বা Auto-Tap Helper চালু করুন)।"
                }
            } catch (_: Exception) {
                // Fall through to URL search intent
            }
        }

        // Strategy 2: Open exact YouTube search results page inside YouTube app
        return try {
            val encoded = URLEncoder.encode(clean, "UTF-8")
            val ytIntent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://www.youtube.com/results?search_query=$encoded")
            ).apply {
                if (hasYouTube) setPackage("com.google.android.youtube")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(ytIntent)
            if (helperOn) {
                "YouTube-এ '$clean' খুঁজে প্রথম ভিডিওটি চালাচ্ছি।"
            } else {
                "YouTube-এ '$clean' খুঁজে দিয়েছি। প্রথম ভিডিওতে ট্যাপ করুন — অথবা Family Setup-এ Auto-Tap Helper চালু করলে আমি নিজেই চালিয়ে দেব!"
            }
        } catch (_: Exception) {
            openAppByPackage(context, "com.google.android.youtube", "YouTube")
        }
    }

    /** Places a direct phone call when CALL_PHONE permission is granted; falls back to ACTION_DIAL. */
    fun placeDirectCall(context: Context, phone: String, name: String): String {
        val cleanPhone = phone.trim()
        if (cleanPhone.isBlank()) {
            return "Family Setup-এ আগে $name-এর ফোন নম্বর যোগ করে দিন।"
        }
        val canCallDirect = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED
        return try {
            val action = if (canCallDirect) Intent.ACTION_CALL else Intent.ACTION_DIAL
            val intent = Intent(action).apply {
                data = Uri.parse("tel:$cleanPhone")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            if (canCallDirect) {
                "$name-কে সরাসরি কল করছি।"
            } else {
                "$name-এর নম্বর ডায়ালারে খুলে দিয়েছি। সরাসরি কল করতে Phone permission চালু করুন।"
            }
        } catch (e: Exception) {
            Log.w("BondhuPhone", "direct call failed: ${e.javaClass.simpleName}")
            "কল করতে পারিনি।"
        }
    }
}
