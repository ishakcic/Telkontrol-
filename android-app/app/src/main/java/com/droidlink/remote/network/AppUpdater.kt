package com.droidlink.remote.network

import android.content.Context
import com.droidlink.remote.BuildConfig
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class UpdateInfo(
    val version: String,
    val downloadUrl: String,
    val notes: String,
    val publishedAt: String = "",
    val assetSizeBytes: Long = 0L
)

object AppUpdater {
    private const val LATEST_RELEASE_API = "https://api.github.com/repos/ishakcic/Telkontrol-/releases/latest"

    fun checkForUpdate(currentVersion: String): UpdateInfo? {
        return try {
            val conn = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "DriodGPP-Updater")
            }
            if (conn.responseCode !in 200..299) {
                conn.disconnect()
                return null
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()

            val json = JSONObject(body)
            val tag = json.optString("tag_name").trim().removePrefix("v").removePrefix("V")
            if (tag.isEmpty() || compareVersions(tag, currentVersion) <= 0) return null

            val assets = json.optJSONArray("assets") ?: return null
            val isServer = BuildConfig.APP_ROLE == "server"
            var apkUrl = ""
            var apkSize = 0L
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val name = a.optString("name")
                if (!name.endsWith(".apk", ignoreCase = true)) continue
                val matches = if (isServer) {
                    name.contains("server", ignoreCase = true)
                } else {
                    name.contains("kontrol", ignoreCase = true) || name.contains("controller", ignoreCase = true)
                }
                if (matches) {
                    apkUrl = a.optString("browser_download_url")
                    apkSize = a.optLong("size", 0L)
                    break
                }
            }
            if (apkUrl.isEmpty()) return null
            UpdateInfo(
                version = tag,
                downloadUrl = apkUrl,
                notes = json.optString("body").trim(),
                publishedAt = json.optString("published_at").take(10),
                assetSizeBytes = apkSize
            )
        } catch (_: Exception) {
            null
        }
    }

    fun canInstallApk(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ctx.packageManager.canRequestPackageInstalls()
        } else {
            true
        }

    fun openInstallPermissionSettings(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:${ctx.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
        }
    }

    fun downloadAndInstall(
        ctx: Context,
        downloadUrl: String,
        onProgress: (Int) -> Unit,
        onReady: () -> Unit,
        onError: (String) -> Unit
    ) {
        if (!canInstallApk(ctx)) {
            openInstallPermissionSettings(ctx)
            onError("Lütfen 'Bilinmeyen uygulamaları yükle' iznini açıp tekrar deneyin")
            return
        }
        try {
            val dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: ctx.cacheDir
            val outFile = File(dir, "driodgpp-${BuildConfig.APP_ROLE}-update.apk")
            if (outFile.exists()) outFile.delete()

            val conn = (URL(downloadUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 15000
                readTimeout = 30000
                setRequestProperty("User-Agent", "DriodGPP-Updater")
            }
            if (conn.responseCode !in 200..299) {
                val code = conn.responseCode
                conn.disconnect()
                onError("Güncelleme indirilemedi (HTTP $code)")
                return
            }
            val total = conn.contentLengthLong
            conn.inputStream.use { input ->
                FileOutputStream(outFile).use { output ->
                    val buf = ByteArray(16 * 1024)
                    var downloaded = 0L
                    var lastPct = -1
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                        downloaded += read
                        if (total > 0) {
                            val pct = ((downloaded * 100) / total).toInt().coerceIn(0, 100)
                            if (pct != lastPct) {
                                lastPct = pct
                                onProgress(pct)
                            }
                        } else {
                            // Content-Length yoksa 10 MB tahmini üzerinden kademeli ilerleme göster
                            val est = ((downloaded * 100) / (10L * 1024L * 1024L)).toInt().coerceIn(5, 95)
                            if (est != lastPct) {
                                lastPct = est
                                onProgress(est)
                            }
                        }
                    }
                }
            }
            conn.disconnect()
            if (!outFile.exists() || outFile.length() < 100_000L) {
                outFile.delete()
                onError("İndirilen güncelleme dosyası bozuk veya eksik")
                return
            }
            onProgress(100)
            onReady()

            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", outFile)
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(installIntent)
        } catch (e: Exception) {
            onError("Güncelleme hatası: ${e.message ?: "Bilinmiyor"}")
        }
    }

    private fun compareVersions(a: String, b: String): Int {
        val pa = a.split(".").map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val pb = b.split(".").map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val maxLen = maxOf(pa.size, pb.size)
        for (i in 0 until maxLen) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }
}
