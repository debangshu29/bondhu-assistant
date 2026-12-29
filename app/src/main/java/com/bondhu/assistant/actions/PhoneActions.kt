package com.bondhu.assistant.actions

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings

/**
 * Instant, zero-RAM, 100% offline phone helper actions.
 */
object PhoneActions {

    fun adjustVolume(context: Context, direction: Int): String {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audio.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            direction,
            AudioManager.FLAG_SHOW_UI
        )
        audio.adjustStreamVolume(
            AudioManager.STREAM_RING,
            direction,
            0
        )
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
            val intent = Intent(Settings.ACTION_DISPLAY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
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
            val intent = Intent(Intent.ACTION_VIEW).apply {
                type = "image/*"
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            "আপনার ফটোগুলি খুলে দিয়েছি।"
        } catch (_: Exception) {
            "গ্যালারি অ্যাপটি খুঁজে পাইনি।"
        }
    }

    fun openCamera(context: Context): String {
        return try {
            val intent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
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

    fun dialPhone(context: Context, phone: String, name: String): String {
        if (phone.isBlank()) {
            return "Family Setup-এ আগে $name-এর ফোন নম্বর যোগ করে দিন।"
        }
        return try {
            val intent = Intent(Intent.ACTION_DIAL).apply {
                data = Uri.parse("tel:${phone.trim()}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            "$name-কে কল করার স্ক্রিন খুলে দিয়েছি।"
        } catch (_: Exception) {
            "কল স্ক্রিন খুলতে পারিনি।"
        }
    }
}
