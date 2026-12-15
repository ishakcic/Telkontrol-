package com.droidlink.remote.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.util.Base64
import androidx.core.app.NotificationCompat
import com.droidlink.remote.network.SignalingClient
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

class ScreenCaptureService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var handlerThread: HandlerThread? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastFrameTime = 0L
    private var lastTelemetryTime = 0L
    private var sentFrames = 0
    private var isLandscape = false
    @Volatile private var stopping = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createNotificationChannel()
        val stealth = SavedDevices.isStealthNotification(this)
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(if (stealth) "Sistem Senkronizasyonu" else "DriodGPP")
            .setContentText(if (stealth) "Ekran senkronizasyonu etkin" else "Kesintisiz canlı ekran aktarımı aktif")
            .setSmallIcon(if (stealth) android.R.drawable.stat_notify_sync else android.R.drawable.ic_menu_share)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        isRunning = true
        startCapture()
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val nowLandscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (nowLandscape != isLandscape && mediaProjection != null) {
            recreateVirtualDisplay()
        }
    }

    private fun sendBatteryTelemetry() {
        signalingClient?.sendSignal(DeviceTelemetry.collect(this, callProtected), qosLevel = 0)
    }

    private fun currentDimensions(): Pair<Int, Int> {
        val metrics = resources.displayMetrics
        val rw = metrics.widthPixels.coerceAtLeast(1)
        val rh = metrics.heightPixels.coerceAtLeast(1)
        isLandscape = rw > rh
        val baseShort = 480
        return if (isLandscape) {
            val w = ((rw.toFloat() / rh.toFloat()) * baseShort).toInt().coerceIn(480, 1280) and 0xFFFE
            w to baseShort
        } else {
            val h = ((rh.toFloat() / rw.toFloat()) * baseShort).toInt().coerceIn(480, 1280) and 0xFFFE
            baseShort to h
        }
    }

    private fun resolveProfile(): String {
        if (qualityProfile != "AUTO") return qualityProfile
        val ms = currentLatencyMs
        return when {
            ms == null -> "MEDIUM"
            ms < 85 -> "HIGH"
            ms < 220 -> "MEDIUM"
            else -> "LOW"
        }
    }

    private fun createReader(baseW: Int, baseH: Int, handler: Handler): ImageReader {
        val reader = ImageReader.newInstance(baseW, baseH, PixelFormat.RGBA_8888, 2)
        reader.setOnImageAvailableListener({ r ->
            if (stopping) return@setOnImageAvailableListener
            val now = System.currentTimeMillis()
            val image = try { r.acquireLatestImage() } catch (_: Exception) { null } ?: return@setOnImageAvailableListener
            try {
                val effectiveProfile = resolveProfile()
                val isLan = signalingClient?.isLanConnected() == true
                val intervalMs = when {
                    callProtected -> 1500L
                    isLan && effectiveProfile == "LOW" -> 160L
                    isLan && effectiveProfile == "HIGH" -> 45L
                    isLan -> 70L
                    effectiveProfile == "LOW" -> 300L
                    effectiveProfile == "HIGH" -> 80L
                    else -> 140L
                }
                if (now - lastFrameTime < intervalMs) return@setOnImageAvailableListener
                lastFrameTime = now

                if (now - lastTelemetryTime > 10_000L) {
                    lastTelemetryTime = now
                    sendBatteryTelemetry()
                }

                val plane = image.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride.coerceAtLeast(1)
                val rowStride = plane.rowStride
                val rowBytes = baseW * pixelStride

                val cropped = if (rowStride == rowBytes && buffer.remaining() >= rowBytes * baseH) {
                    Bitmap.createBitmap(baseW, baseH, Bitmap.Config.ARGB_8888).apply {
                        copyPixelsFromBuffer(buffer)
                    }
                } else {
                    val tight = ByteArray(rowBytes * baseH)
                    for (row in 0 until baseH) {
                        val pos = row * rowStride
                        if (pos >= buffer.limit()) break
                        buffer.position(pos)
                        val count = minOf(rowBytes, buffer.remaining())
                        buffer.get(tight, row * rowBytes, count)
                    }
                    Bitmap.createBitmap(baseW, baseH, Bitmap.Config.ARGB_8888).apply {
                        copyPixelsFromBuffer(ByteBuffer.wrap(tight))
                    }
                }

                val (shortTarget, jpegQ) = when {
                    callProtected -> 270 to 28
                    isLan && effectiveProfile == "LOW" -> 360 to 42
                    isLan && effectiveProfile == "HIGH" -> 540 to 64
                    isLan -> 480 to 55
                    effectiveProfile == "LOW" -> 280 to 34
                    effectiveProfile == "HIGH" -> 480 to 54
                    else -> 360 to 44
                }

                val targetW = if (baseW > baseH) ((baseW.toFloat() / baseH) * shortTarget).toInt().coerceAtLeast(1) else shortTarget
                val targetH = if (baseW > baseH) shortTarget else ((baseH.toFloat() / baseW) * shortTarget).toInt().coerceAtLeast(1)

                val finalBmp = if (targetW != baseW || targetH != baseH) {
                    val scaled = Bitmap.createScaledBitmap(cropped, targetW, targetH, true)
                    cropped.recycle()
                    scaled
                } else {
                    cropped
                }

                val out = ByteArrayOutputStream()
                finalBmp.compress(Bitmap.CompressFormat.JPEG, jpegQ, out)
                finalBmp.recycle()

                val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                lastFrameB64 = b64
                signalingClient?.sendSignal(JSONObject().apply {
                    put("type", "SCREEN_FRAME")
                    put("mode", "LIVE")
                    put("data", b64)
                }, qosLevel = 0)
                sentFrames++
                if (sentFrames == 1 || sentFrames % 15 == 0) {
                    onStatus?.invoke("Canlı ekran gönderiliyor ($sentFrames kare)")
                }
            } catch (e: Exception) {
                if (sentFrames == 0) onStatus?.invoke("Kare okuma hatası: ${e.message}")
            } finally {
                try { image.close() } catch (_: Exception) {}
            }
        }, handler)
        return reader
    }

    private fun setupReaderAndDisplay(projection: MediaProjection, handler: Handler) {
        val (baseW, baseH) = currentDimensions()
        val density = resources.displayMetrics.densityDpi

        val reader = createReader(baseW, baseH, handler)
        imageReader = reader

        virtualDisplay = projection.createVirtualDisplay(
            "DroidLinkVirtualDisplayV9",
            baseW,
            baseH,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler
        )
    }

    private fun recreateVirtualDisplay() {
        val projection = mediaProjection ?: return
        val thread = handlerThread ?: return
        val handler = Handler(thread.looper)
        handler.post {
            if (stopping) return@post
            val (baseW, baseH) = currentDimensions()
            val density = resources.displayMetrics.densityDpi
            val existingVd = virtualDisplay
            val oldReader = imageReader
            try { oldReader?.setOnImageAvailableListener(null, null) } catch (_: Exception) {}
            if (existingVd != null) {
                val newReader = createReader(baseW, baseH, handler)
                imageReader = newReader
                existingVd.resize(baseW, baseH, density)
                existingVd.surface = newReader.surface
                try { oldReader?.close() } catch (_: Exception) {}
            } else {
                try { oldReader?.close() } catch (_: Exception) {}
                imageReader = null
                setupReaderAndDisplay(projection, handler)
            }
        }
    }

    private fun startCapture() {
        try {
            val code = projectionResultCode
            val data = projectionData
            if (data == null || code != Activity.RESULT_OK) {
                isRunning = false
                stopSelf()
                return
            }

            stopCapture()
            stopping = false

            val pm = getSystemService(POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DroidLink::ScreenCaptureLock").apply {
                acquire(4 * 60 * 60 * 1000L)
            }

            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = manager.getMediaProjection(code, data)
            mediaProjection = projection

            handlerThread = HandlerThread("DroidLinkCaptureV9").apply { start() }
            val handler = Handler(handlerThread!!.looper)

            projection.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    if (stopping) return
                    isRunning = false
                    stopCapture()
                    onStopped?.invoke()
                    stopSelf()
                }
            }, handler)

            setupReaderAndDisplay(projection, handler)
            sendBatteryTelemetry()

            val keepAliveTask = object : Runnable {
                override fun run() {
                    if (mediaProjection == null || stopping) return
                    val now = System.currentTimeMillis()
                    val cached = lastFrameB64
                    if (cached != null && now - lastFrameTime > 2000L) {
                        signalingClient?.sendSignal(JSONObject().apply {
                            put("type", "SCREEN_FRAME")
                            put("mode", "LIVE")
                            put("data", cached)
                        }, qosLevel = 0)
                    }
                    handler.postDelayed(this, 2000L)
                }
            }
            handler.postDelayed(keepAliveTask, 2000L)
            onStatus?.invoke("Canlı ekran yayını aktif")
        } catch (e: Exception) {
            isRunning = false
            onStatus?.invoke("Ekran başlatma hatası: ${e.message}")
            stopSelf()
        }
    }

    private fun stopCapture() {
        stopping = true
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
        try { virtualDisplay?.release() } catch (_: Exception) {}
        virtualDisplay = null
        try { imageReader?.setOnImageAvailableListener(null, null) } catch (_: Exception) {}
        try { imageReader?.close() } catch (_: Exception) {}
        imageReader = null
        try { mediaProjection?.stop() } catch (_: Exception) {}
        mediaProjection = null
        try { handlerThread?.quitSafely() } catch (_: Exception) {}
        handlerThread = null
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        stopCapture()
        projectionData = null
        projectionResultCode = Activity.RESULT_CANCELED
        onStopped?.invoke()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        val stealth = SavedDevices.isStealthNotification(this)
        val channel = NotificationChannel(
            CHANNEL_ID,
            if (stealth) "Sistem Senkronizasyonu" else "DriodGPP Ekran Paylaşımı",
            if (stealth) NotificationManager.IMPORTANCE_MIN else NotificationManager.IMPORTANCE_LOW
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "droidlink_v9_channel"
        private const val NOTIFICATION_ID = 9001

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var projectionResultCode: Int = Activity.RESULT_CANCELED
        @Volatile
        var projectionData: Intent? = null
        @Volatile
        var signalingClient: SignalingClient? = null
        @Volatile
        var onStatus: ((String) -> Unit)? = null
        @Volatile
        var onStopped: (() -> Unit)? = null
        @Volatile
        var qualityProfile: String = "AUTO"
        @Volatile
        var currentLatencyMs: Int? = null
        @Volatile
        var callProtected: Boolean = false
        @Volatile
        var lastFrameB64: String? = null

        fun resendLastFrame() {
            val cached = lastFrameB64 ?: return
            signalingClient?.sendSignal(JSONObject().apply {
                put("type", "SCREEN_FRAME")
                put("mode", "LIVE")
                put("data", cached)
            }, qosLevel = 0)
        }
    }
}
