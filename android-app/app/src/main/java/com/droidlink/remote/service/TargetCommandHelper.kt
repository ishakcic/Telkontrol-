package com.droidlink.remote.service

import android.app.AppOpsManager
import android.content.Context
import android.os.Process
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.util.Base64
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Environment
import android.view.KeyEvent
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import com.droidlink.remote.network.SignalingClient
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

object TargetCommandHelper {
    private const val CHUNK_SIZE = 24 * 1024
    private const val MAX_FILE_BYTES = 20L * 1024L * 1024L
    private const val MAX_BUFFER_BYTES = 1_048_576L
    private const val MAX_CHUNKS = 1000

    private class PushBuffer(val chunks: ConcurrentHashMap<Int, ByteArray> = ConcurrentHashMap())

    private val incomingPushes = ConcurrentHashMap<String, PushBuffer>()
    private val pushExecutor = Executors.newSingleThreadExecutor()
    private val sendCancelled = AtomicBoolean(false)

    fun cancelFileTransfer(direction: String) {
        if (direction == "push") {
            incomingPushes.clear()
        } else {
            sendCancelled.set(true)
        }
    }

    fun listInstalledApps(ctx: Context): JSONArray {
        val pm = ctx.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, android.content.pm.PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
        val seen = HashSet<String>()
        val items = resolved.mapNotNull { ri ->
            val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
            if (pkg == ctx.packageName || !seen.add(pkg)) return@mapNotNull null
            val label = ri.loadLabel(pm)?.toString()?.trim().orEmpty().ifEmpty { pkg }
            label to pkg
        }.sortedBy { it.first.lowercase() }.take(150)

        val arr = JSONArray()
        for ((label, pkg) in items) {
            arr.put(JSONObject().put("label", label).put("pkg", pkg))
        }
        return arr
    }

    fun launchApp(ctx: Context, pkg: String): Boolean {
        if (pkg.isBlank()) return false
        return try {
            val intent = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return false
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun adjustAudio(ctx: Context, action: String): Boolean {
        return try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            when (action) {
                "VOL_UP" -> {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                    true
                }
                "VOL_DOWN" -> {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                    true
                }
                "MUTE" -> {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI)
                    true
                }
                "MEDIA_PLAY_PAUSE" -> dispatchMediaKey(am, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                "MEDIA_NEXT" -> dispatchMediaKey(am, KeyEvent.KEYCODE_MEDIA_NEXT)
                "MEDIA_PREV" -> dispatchMediaKey(am, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                else -> false
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun dispatchMediaKey(am: AudioManager, keyCode: Int): Boolean {
        val now = SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        am.dispatchMediaKeyEvent(KeyEvent(now, now + 10, KeyEvent.ACTION_UP, keyCode, 0))
        return true
    }

    fun sendFileList(ctx: Context, client: SignalingClient) {
        val tree = SharedFolder.saved(ctx)
        if (tree == null && !SharedFolder.hasAllFilesAccess()) {
            client.sendSignal(JSONObject().apply {
                put("type", "FILE_LIST_RES")
                put("files", JSONArray())
                put("error", "Hedef cihazda paylaşılan klasör seçilmemiş")
            }, 1)
            return
        }
        val arr = JSONArray()
        for (e in SharedFolder.list(ctx, tree)) {
            arr.put(JSONObject().put("name", e.name).put("size", e.size))
        }
        client.sendSignal(JSONObject().apply {
            put("type", "FILE_LIST_RES")
            put("files", arr)
        }, 1)
    }

    fun sendFile(ctx: Context, name: String, client: SignalingClient, onStatus: (String) -> Unit) {
        sendCancelled.set(false)
        fun fail(reason: String) {
            client.sendBlocking(JSONObject().apply {
                put("type", "FILE_ERR")
                put("reason", reason)
            })
        }

        val tree = SharedFolder.saved(ctx)
        if (tree == null && !SharedFolder.hasAllFilesAccess()) {
            fail("Hedef cihazda paylaşılan klasör seçilmemiş")
            return
        }
        val entry = SharedFolder.list(ctx, tree).firstOrNull { it.name == name }
        if (entry == null) {
            fail("Dosya bulunamadı")
            return
        }
        if (entry.size > MAX_FILE_BYTES) {
            fail("Dosya 20 MB sınırını aşıyor")
            return
        }
        val stream = SharedFolder.open(ctx, tree, entry)
        if (stream == null) {
            fail("Dosya okunamadı")
            return
        }

        val knownTotal = if (entry.size > 0L) {
            maxOf(1, ((entry.size + CHUNK_SIZE - 1) / CHUNK_SIZE).toInt())
        } else {
            -1
        }

        val buf = ByteArray(CHUNK_SIZE)
        var idx = 0
        var totalSentBytes = 0L
        stream.use { input ->
            while (true) {
                if (sendCancelled.get()) {
                    onStatus("Dosya aktarımı iptal edildi")
                    return
                }
                val read = input.read(buf)
                if (read <= 0) break
                totalSentBytes += read
                if (totalSentBytes > MAX_FILE_BYTES) {
                    fail("Dosya 20 MB sınırını aşıyor")
                    return
                }

                var waitMs = 0
                while (client.isDataChannelOpen() && client.getBufferedAmount() > MAX_BUFFER_BYTES && !sendCancelled.get() && waitMs < 5000) {
                    try { Thread.sleep(15) } catch (_: InterruptedException) { break }
                    waitMs += 15
                }
                if (sendCancelled.get()) {
                    onStatus("Dosya aktarımı iptal edildi")
                    return
                }

                val b64 = Base64.encodeToString(buf, 0, read, Base64.NO_WRAP)
                val ok = client.sendBlocking(JSONObject().apply {
                    put("type", "FILE_CHUNK")
                    put("name", name)
                    put("idx", idx)
                    put("total", knownTotal)
                    put("data", b64)
                })
                if (!ok) {
                    onStatus("Dosya gönderimi yarıda kesildi")
                    return
                }
                idx++
                if (!client.isDataChannelOpen() && idx % 10 == 0) {
                    try { Thread.sleep(20) } catch (_: InterruptedException) {}
                }
            }
        }
        if (sendCancelled.get()) {
            onStatus("Dosya aktarımı iptal edildi")
            return
        }
        client.sendBlocking(JSONObject().apply {
            put("type", "FILE_DONE")
            put("name", name)
            put("totalChunks", idx)
        })
        onStatus("Dosya gönderildi: $name")
    }

    fun enqueuePushChunk(msg: JSONObject) {
        pushExecutor.execute { handlePushChunk(msg) }
    }

    fun enqueuePushDone(ctx: Context, msg: JSONObject, client: SignalingClient?, onStatus: (String) -> Unit) {
        pushExecutor.execute { handlePushDone(ctx, msg, client, onStatus) }
    }

    fun handlePushChunk(msg: JSONObject) {
        val name = msg.optString("name")
        val idx = msg.optInt("idx", -1)
        val b64 = msg.optString("data")
        if (name.isEmpty() || idx < 0 || idx >= MAX_CHUNKS || b64.isEmpty()) return
        try {
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            val buf = incomingPushes.getOrPut(name) { PushBuffer() }
            buf.chunks[idx] = bytes
        } catch (_: Exception) {
        }
    }

    fun handlePushDone(ctx: Context, msg: JSONObject, client: SignalingClient?, onStatus: (String) -> Unit) {
        val name = msg.optString("name")
        val total = msg.optInt("totalChunks", 0)
        val buf = incomingPushes.remove(name)
        if (total < 0 || (total > 0 && buf == null)) {
            client?.sendSignal(
                JSONObject().put("type", "FILE_PUSH_RES").put("ok", false).put("reason", "Boş veya eksik dosya: $name"),
                1
            )
            return
        }
        for (i in 0 until total) {
            if (buf?.chunks?.get(i) == null) {
                client?.sendSignal(JSONObject().put("type", "FILE_PUSH_RES").put("ok", false).put("reason", "Parça eksik: $name"), 1)
                return
            }
        }
        val saved = FileSaver.saveFromChunks(ctx, name, total) { idx -> buf?.chunks?.get(idx) }
        buf?.chunks?.clear()
        if (saved != null) {
            onStatus("Dosya alındı: $saved")
            client?.sendSignal(JSONObject().put("type", "FILE_PUSH_RES").put("ok", true).put("path", saved), 1)
        } else {
            client?.sendSignal(JSONObject().put("type", "FILE_PUSH_RES").put("ok", false).put("reason", "Kaydedilemedi"), 1)
        }
    }

    fun sendFileThumbnail(ctx: Context, name: String, client: SignalingClient) {
        val tree = SharedFolder.saved(ctx)
        if (tree == null && !SharedFolder.hasAllFilesAccess()) return
        val entry = SharedFolder.list(ctx, tree).firstOrNull { it.name == name } ?: return
        val lower = name.lowercase()
        val isImage = lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") || lower.endsWith(".webp")
        val isVideo = lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".webm")
        if (!isImage && !isVideo) return
        try {
            var bmp: Bitmap? = null
            if (isImage) {
                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                SharedFolder.open(ctx, tree, entry)?.use { input ->
                    BitmapFactory.decodeStream(input, null, boundsOpts)
                }
                var sample = 1
                while (boundsOpts.outWidth / sample > 240 || boundsOpts.outHeight / sample > 240) {
                    sample *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                SharedFolder.open(ctx, tree, entry)?.use { input ->
                    bmp = BitmapFactory.decodeStream(input, null, decodeOpts)
                }
            } else if (isVideo && entry.isLocalPath) {
                val mmr = MediaMetadataRetriever()
                try {
                    mmr.setDataSource(entry.docId)
                    bmp = mmr.getFrameAtTime(0L)
                } finally {
                    try { mmr.release() } catch (_: Exception) {}
                }
            }
            val loaded = bmp ?: return
            val targetW = 160
            val targetH = (loaded.height * targetW / loaded.width.coerceAtLeast(1)).coerceIn(1, 240)
            val scaled = Bitmap.createScaledBitmap(loaded, targetW, targetH, true)
            if (scaled !== loaded) loaded.recycle()
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 70, out)
            scaled.recycle()
            val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            client.sendSignal(JSONObject().apply {
                put("type", "FILE_THUMB_RES")
                put("name", name)
                put("data", b64)
            }, 0)
        } catch (_: Exception) {
        }
    }

    fun renameFile(ctx: Context, oldName: String, newName: String, client: SignalingClient) {
        val tree = SharedFolder.saved(ctx)
        val entry = SharedFolder.list(ctx, tree).firstOrNull { it.name == oldName }
        val ok = entry != null && SharedFolder.rename(ctx, tree, entry, newName)
        client.sendSignal(JSONObject().apply {
            put("type", "FILE_OP_RES")
            put("op", "rename")
            put("ok", ok)
            put("name", oldName)
            put("newName", newName)
        }, 1)
        if (ok) sendFileList(ctx, client)
    }

    fun deleteFile(ctx: Context, name: String, client: SignalingClient) {
        val tree = SharedFolder.saved(ctx)
        val entry = SharedFolder.list(ctx, tree).firstOrNull { it.name == name }
        val ok = entry != null && SharedFolder.delete(ctx, tree, entry)
        client.sendSignal(JSONObject().apply {
            put("type", "FILE_OP_RES")
            put("op", "delete")
            put("ok", ok)
            put("name", name)
        }, 1)
        if (ok) sendFileList(ctx, client)
    }

    fun installApk(ctx: Context, name: String, silentRoot: Boolean, client: SignalingClient) {
        fun report(ok: Boolean, reason: String) {
            client.sendSignal(JSONObject().apply {
                put("type", "APK_INSTALL_RES")
                put("ok", ok)
                put("name", name)
                put("reason", reason)
            }, 1)
        }
        try {
            val tree = SharedFolder.saved(ctx)
            val entry = SharedFolder.list(ctx, tree).firstOrNull { it.name == name }
            var apkFile: File? = null
            if (entry != null && entry.isLocalPath) {
                apkFile = File(entry.docId)
            } else if (entry != null) {
                val dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: ctx.cacheDir
                val tmp = File(dir, name.replace(Regex("""[\\/:*?"<>|]"""), "_"))
                SharedFolder.open(ctx, tree, entry)?.use { input ->
                    FileOutputStream(tmp).use { output -> input.copyTo(output) }
                }
                if (tmp.exists() && tmp.length() > 10_000L) apkFile = tmp
            } else {
                val dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val f = File(dl, name)
                if (f.exists()) apkFile = f
            }
            if (apkFile == null || !apkFile.exists()) {
                report(false, "APK dosyası bulunamadı: $name")
                return
            }
            if (silentRoot) {
                val safePath = apkFile.absolutePath.replace("\\", "\\\\").replace("\"", "\\\"")
                val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", "pm install -r \"$safePath\""))
                val exit = proc.waitFor()
                if (exit == 0) {
                    report(true, "Root ile sessiz APK kurulumu tamamlandı: $name")
                    return
                }
            }
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(intent)
            report(true, if (silentRoot) "Root kurulumu başarısız, normal yükleyici açıldı" else "APK yükleyici açıldı: $name")
        } catch (e: Exception) {
            report(false, "APK kurulum hatası: ${e.message ?: "Bilinmiyor"}")
        }
    }

    @Suppress("DEPRECATION")
    fun hasProjectMediaAppOp(ctx: Context): Boolean {
        return try {
            val aom = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                aom.unsafeCheckOpNoThrow("android:project_media", Process.myUid(), ctx.packageName)
            } else {
                aom.checkOpNoThrow("android:project_media", Process.myUid(), ctx.packageName)
            }
            mode == AppOpsManager.MODE_ALLOWED
        } catch (_: Exception) {
            false
        }
    }

    fun grantProjectMediaWithRoot(ctx: Context): Pair<Boolean, String> {
        return try {
            val proc = Runtime.getRuntime().exec(
                arrayOf("su", "-c", "appops set ${ctx.packageName} PROJECT_MEDIA allow")
            )
            val exit = proc.waitFor()
            val granted = hasProjectMediaAppOp(ctx)
            if (exit == 0 || granted) {
                true to "Root ile onaysız ekran izni (PROJECT_MEDIA) verildi"
            } else {
                false to "Root izni alınamadı veya cihaz rootlu değil"
            }
        } catch (e: Exception) {
            false to "Root komutu çalıştırılamadı: ${e.message ?: "su bulunamadı"}"
        }
    }
}
