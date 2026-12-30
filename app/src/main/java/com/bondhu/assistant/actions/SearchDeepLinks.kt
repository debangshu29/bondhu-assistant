package com.bondhu.assistant.actions

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import java.net.URLEncoder

/**
 * Instant 1-step Android search deep-links for popular Indian apps!
 * Jumps straight into search results instead of wasting 3–5 slow Vision Agent steps hunting for search bars.
 */
object SearchDeepLinks {

    private const val TAG = "BondhuDeepLink"

    /** Pure URI builder (unit-testable!). Returns (packageName, searchUri) or null if unsupported. */
    fun buildSearchUri(appName: String, query: String): Pair<String, String>? {
        val q = query.trim()
        if (q.isBlank()) return null
        val enc = URLEncoder.encode(q, "UTF-8")
        val low = appName.trim().lowercase()
        return when {
            low.contains("amazon") -> "in.amazon.mShop.android.shopping" to "https://www.amazon.in/s?k=$enc"
            low.contains("flipkart") -> "com.flipkart.android" to "https://www.flipkart.com/search?q=$enc"
            low.contains("youtube") -> "com.google.android.youtube" to "https://www.youtube.com/results?search_query=$enc"
            low.contains("maps") -> "com.google.android.apps.maps" to "geo:0,0?q=$enc"
            low.contains("zomato") -> "com.application.zomato" to "https://www.zomato.com/search?q=$enc"
            low.contains("swiggy") -> "in.swiggy.android" to "https://www.swiggy.com/search?query=$enc"
            low.contains("blinkit") -> "com.grofers.customerapp" to "https://blinkit.com/s/?q=$enc"
            low.contains("zepto") -> "com.zeptoconsumerapp" to "https://www.zeptonow.com/search?query=$enc"
            low.contains("jiomart") -> "com.jpl.jiomart" to "https://www.jiomart.com/search/$enc"
            low.contains("myntra") -> "com.myntra.android" to "https://www.myntra.com/$enc"
            else -> null
        }
    }

    /** Tries opening the official app straight to the search results page; returns true if launched! */
    fun tryOpenDirectSearch(context: Context, appName: String, query: String): Boolean {
        val (pkg, uriStr) = buildSearchUri(appName, query) ?: return false
        if (context.packageManager.getLaunchIntentForPackage(pkg) == null) return false
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uriStr)).apply {
                setPackage(pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            Log.i(TAG, "Opened direct search deep-link: $pkg -> $query")
            true
        } catch (e: Exception) {
            Log.w(TAG, "Deep-link not handled by $pkg (${e.javaClass.simpleName}) — falling back to Vision")
            false
        }
    }
}
