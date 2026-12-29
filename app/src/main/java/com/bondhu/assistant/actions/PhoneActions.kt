package com.bondhu.assistant.actions

import android.Manifest
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.content.ContextCompat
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
        } catch (_: Exception) {
            openSettings(context)
        }
    }

    fun openDisplaySettings(context: Context): String {
        return try {
            context.startActivity(
                Intent(Settings.ACTION_DISPLAY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            "Display ও text size settings খুলে দিয়েছি।"
        } catch (_: Exception) {
            openSettings(context)
        }
    }

    fun openSettings(context: Context): String {
        return try {
            context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Settings খুলে দিয়েছি।"
        } catch (_: Exception) {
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
        } catch (_: Exception) {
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
        } catch (_: Exception) {
            "Camera খুলতে পারিনি।"
        }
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

    /** Searches & plays a song/video directly in YouTube instead of just opening the home screen! */
    fun playOnYouTube(context: Context, query: String): String {
        val clean = query.trim()
        if (clean.isBlank()) {
            return openAppByPackage(context, "com.google.android.youtube", "YouTube")
        }
        // 1. Official Media Play-From-Search targeting YouTube
        try {
            val playIntent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                putExtra(SearchManager.QUERY, clean)
                putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                setPackage("com.google.android.youtube")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (playIntent.resolveActivity(context.packageManager) != null) {
                context.startActivity(playIntent)
                return "YouTube-এ '$clean' চালাচ্ছি।"
            }
        } catch (_: Exception) {
        }
        // 2. YouTube in-app search intent
        try {
            val searchIntent = Intent(Intent.ACTION_SEARCH).apply {
                setPackage("com.google.android.youtube")
                putExtra(SearchManager.QUERY, clean)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (searchIntent.resolveActivity(context.packageManager) != null) {
                context.startActivity(searchIntent)
                return "YouTube-এ '$clean' খুঁজে খুলে দিয়েছি।"
            }
        } catch (_: Exception) {
        }
        // 3. Fallback YouTube search URL
        return try {
            val encoded = URLEncoder.encode(clean, "UTF-8")
            val urlIntent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://www.youtube.com/results?search_query=$encoded")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(urlIntent)
            "YouTube-এ '$clean' খুলে দিয়েছি।"
        } catch (_: Exception) {
            "YouTube খুলতে পারিনি।"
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
        } catch (_: Exception) {
            "কল করতে পারিনি।"
        }
    }
}
