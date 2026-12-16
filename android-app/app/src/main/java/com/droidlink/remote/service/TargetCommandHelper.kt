package com.droidlink.remote.service

import android.app.AppOpsManager
import android.content.Context
import android.os.Process
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.util.Base64
import android.view.KeyEvent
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
