package com.droidlink.remote.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.app.ActivityManager
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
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

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createNotificationChannel()
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("DriodGPP")
            .setContentText("Kesintisiz canlı ekran aktarımı aktif")
            .setSmallIcon(android.R.drawable.ic_menu_share)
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

        startCapture()
        return START_NOT_STICKY
    }

    private fun sendBatteryTelemetry() {
        val bm = getSystemService(BATTERY_SERVICE) as BatteryManager
        val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val charging = bm.isCharging

        val batIntent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val tempTenths = batIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        val tempC = if (tempTenths > 0) tempTenths / 10.0 else -1.0

        val am = getSystemService(ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val ramFreeMb = mi.availMem / (1024L * 1024L)

        val stat = StatFs(Environment.getDataDirectory().path)
        val storageFreeGb = stat.availableBytes / (1024.0 * 1024.0 * 1024.0)

        val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val netType = when {
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "Wi-Fi"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "Mobil"
            else -> "Ağ"
        }

        signalingClient?.sendSignal(JSONObject().apply {
            put("type", "TELEMETRY")
            put("battery", level)
            put("charging", charging)
            put("tempC", tempC)
            put("ramFreeMb", ramFreeMb)
            put("storageFreeGb", storageFreeGb)
            put("netType", netType)
            put("callProtected", callProtected)
        }, qosLevel = 0)
    }

    private fun startCapture() {
        try {
            val code = projectionResultCode
            val data = projectionData ?: return
            if (code != Activity.RESULT_OK) return

            stopCapture()

            val pm = getSystemService(POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DroidLink::ScreenCaptureLock").apply {
                acquire(4 * 60 * 60 * 1000L)
            }

            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = manager.getMediaProjection(code, data)
            mediaProjection = projection

            val baseW = 480
            val baseH = 854
            val density = resources.displayMetrics.densityDpi

            handlerThread = HandlerThread("DroidLinkCaptureV9").apply { start() }
            val handler = Handler(handlerThread!!.looper)

            projection.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    stopCapture()
                    onStopped?.invoke()
                }
            }, handler)

            imageReader = ImageReader.newInstance(baseW, baseH, PixelFormat.RGBA_8888, 2)
            imageReader?.setOnImageAvailableListener({ reader ->
                val now = System.currentTimeMillis()
                val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
                try {
                    val intervalMs = when {
                        callProtected -> 1500L
                        qualityProfile == "LOW" -> 320L
                        qualityProfile == "HIGH" -> 90L
                        else -> 160L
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

                    val (targetW, targetH, jpegQ) = when {
                        callProtected -> Triple(270, 480, 28)
                        qualityProfile == "LOW" -> Triple(270, 480, 32)
                        qualityProfile == "HIGH" -> Triple(480, 854, 52)
                        else -> Triple(360, 640, 42)
                    }

                    val finalBmp = if (targetW != baseW) {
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
                        put("data", b64)
                    }, qosLevel = 0)
                    sentFrames++
                    if (sentFrames == 1 || sentFrames % 15 == 0) {
                        onStatus?.invoke("Canlı ekran gönderiliyor ($sentFrames kare)")
                    }
                } catch (e: Exception) {
                    if (sentFrames == 0) onStatus?.invoke("Kare okuma hatası: ${e.message}")
                } finally {
                    image.close()
                }
            }, handler)

            virtualDisplay = projection.createVirtualDisplay(
                "DroidLinkVirtualDisplayV9",
                baseW,
                baseH,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader?.surface,
                null,
                handler
            )
            sendBatteryTelemetry()
            val keepAliveTask = object : Runnable {
                override fun run() {
                    if (mediaProjection == null) return
                    val now = System.currentTimeMillis()
                    val cached = lastFrameB64
                    if (cached != null && now - lastFrameTime > 2000L) {
                        signalingClient?.sendSignal(JSONObject().apply {
                            put("type", "SCREEN_FRAME")
                            put("data", cached)
                        }, qosLevel = 0)
                    }
                    handler.postDelayed(this, 2000L)
                }
            }
            handler.postDelayed(keepAliveTask, 2000L)
            onStatus?.invoke("Canlı ekran yayını aktif")
        } catch (e: Exception) {
            onStatus?.invoke("Ekran başlatma hatası: ${e.message}")
        }
    }

    private fun stopCapture() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (e: Exception) {
                    if (sentFrames == 0) onStatus?.invoke("Kare okuma hatası: ${e.message}")
        }
        wakeLock = null
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        mediaProjection?.stop()
        mediaProjection = null
        handlerThread?.quitSafely()
        handlerThread = null
    }

    override fun onDestroy() {
        super.onDestroy()
        stopCapture()
        onStopped?.invoke()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "DriodGPP Ekran Paylaşımı",
            NotificationManager.IMPORTANCE_LOW
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "droidlink_v9_channel"
        private const val NOTIFICATION_ID = 9001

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
        var qualityProfile: String = "MEDIUM"
        @Volatile
        var callProtected: Boolean = false
        @Volatile
        var lastFrameB64: String? = null

        fun resendLastFrame() {
            val cached = lastFrameB64 ?: return
            signalingClient?.sendSignal(JSONObject().apply {
                put("type", "SCREEN_FRAME")
                put("data", cached)
            }, qosLevel = 0)
        }
    }
}
