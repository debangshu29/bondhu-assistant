package com.bondhu.assistant.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sha256: String,
    val notes: String
)

sealed class UpdateCheckResult {
    data class Available(val info: UpdateInfo, val installedCode: Int) : UpdateCheckResult()
    data class UpToDate(val currentVersion: String, val currentCode: Int) : UpdateCheckResult()
    data class Error(val message: String) : UpdateCheckResult()
}

/**
 * Simple, safe in-app APK updater.
 * Reads the installed versionCode LIVE from Android PackageManager (never a cached
 * BuildConfig constant that Kotlin incremental compilation could inline stale).
 */
object BondhuUpdater {

    fun installedVersionCode(context: Context): Int {
        return try {
            val pkg = context.packageManager.getPackageInfo(context.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkg.longVersionCode.toInt()
            } else {
                @Suppress("DEPRECATION")
                pkg.versionCode
            }
        } catch (_: Exception) {
            0
        }
    }

    fun installedVersionName(context: Context): String {
        return try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "unknown"
        } catch (_: Exception) {
            "unknown"
        }
    }

    suspend fun checkForUpdate(context: Context, manifestUrl: String): UpdateCheckResult =
        withContext(Dispatchers.IO) {
            val cleanUrl = manifestUrl.trim()
            if (cleanUrl.isBlank()) {
                return@withContext UpdateCheckResult.Error("Paste your update URL first.")
            }
            try {
                val conn = (URL(cleanUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8000
                    readTimeout = 10000
                    setRequestProperty("Cache-Control", "no-cache")
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    conn.disconnect()
                    return@withContext UpdateCheckResult.Error("Update server replied HTTP $code.")
                }
                val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
                conn.disconnect()

                val json = JSONObject(body)
                val info = UpdateInfo(
                    versionCode = json.getInt("versionCode"),
                    versionName = json.optString("versionName", "new"),
                    apkUrl = resolveApkUrl(cleanUrl, json.getString("apkUrl")),
                    sha256 = json.optString("sha256", "").lowercase(),
                    notes = json.optString("notes", "")
                )

                val currentCode = installedVersionCode(context)
                val currentName = installedVersionName(context)
                if (info.versionCode > currentCode) {
                    UpdateCheckResult.Available(info, currentCode)
                } else {
                    UpdateCheckResult.UpToDate(currentName, currentCode)
                }
            } catch (e: Exception) {
                UpdateCheckResult.Error(
                    "Could not reach update server. Check internet & URL (${e.javaClass.simpleName})."
                )
            }
        }

    suspend fun downloadAndVerify(
        context: Context,
        info: UpdateInfo,
        onProgress: (Float) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            val cacheDir = File(context.cacheDir, "updates").apply { mkdirs() }
            // v3.0 cleanup: remove stale previously downloaded APKs so cache doesn't bloat on 4 GB phones
            cacheDir.listFiles()?.forEach { old ->
                if (old.isFile && old.name.startsWith("bondhu-update-") && old.name != "bondhu-update-${info.versionCode}.apk") {
                    old.delete()
                }
            }
            val outFile = File(cacheDir, "bondhu-update-${info.versionCode}.apk")
            if (outFile.exists()) outFile.delete()
            if (!info.apkUrl.startsWith("https://")) {
                return@withContext Result.failure(SecurityException("Only HTTPS update downloads are allowed."))
            }

            val conn = (URL(info.apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10000
                readTimeout = 30000
                instanceFollowRedirects = true
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                conn.disconnect()
                return@withContext Result.failure(IllegalStateException("Download failed (HTTP $code)."))
            }

            val total = conn.contentLengthLong.coerceAtLeast(1L)
            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L

            BufferedInputStream(conn.inputStream).use { input ->
                FileOutputStream(outFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        downloaded += read
                        onProgress((downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                    }
                }
            }
            conn.disconnect()

            if (info.sha256.isBlank()) {
                outFile.delete()
                return@withContext Result.failure(
                    SecurityException("Missing SHA-256 checksum in update manifest — aborted for safety.")
                )
            }
            val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actualHash.equals(info.sha256, ignoreCase = true)) {
                outFile.delete()
                return@withContext Result.failure(
                    SecurityException("Checksum mismatch — update aborted for safety.")
                )
            }
            // Verify downloaded APK matches the installed app's signing certificate (prevents spoofed updates!)
            if (!verifySigningCertMatches(context, outFile)) {
                outFile.delete()
                return@withContext Result.failure(
                    SecurityException("APK signing certificate does not match installed Bondhu — update aborted.")
                )
            }
            Result.success(outFile)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun launchInstaller(context: Context, apkFile: File): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return "Please allow 'Install unknown apps' for Bondhu, then tap Install Update again."
        }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(installIntent)
        return null
    }

    private fun verifySigningCertMatches(context: Context, apkFile: File): Boolean {
        return try {
            val pm = context.packageManager
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                @Suppress("DEPRECATION")
                android.content.pm.PackageManager.GET_SIGNATURES
            }
            val installed = pm.getPackageInfo(context.packageName, flags)
            val archive = pm.getPackageArchiveInfo(apkFile.absolutePath, flags) ?: return false
            val instSigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                installed.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet().orEmpty()
            } else {
                @Suppress("DEPRECATION")
                installed.signatures?.map { it.toCharsString() }?.toSet().orEmpty()
            }
            val archSigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                archive.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet().orEmpty()
            } else {
                @Suppress("DEPRECATION")
                archive.signatures?.map { it.toCharsString() }?.toSet().orEmpty()
            }
            instSigs.isNotEmpty() && instSigs == archSigs
        } catch (_: Exception) {
            false
        }
    }

    private fun resolveApkUrl(manifestUrl: String, apkField: String): String {
        if (apkField.startsWith("https://")) return apkField
        if (apkField.startsWith("http://")) return apkField.replaceFirst("http://", "https://")
        val base = manifestUrl.substringBeforeLast("/")
        return "$base/${apkField.trimStart('/')}"
    }
}
