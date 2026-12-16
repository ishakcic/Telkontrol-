package com.droidlink.remote.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.DisplayMetrics
import android.view.Display
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.droidlink.remote.network.SignalingClient
import org.json.JSONObject

class ScreenCaptureService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var displayListener: DisplayManager.DisplayListener? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastRawW = 0
    private var lastRawH = 0

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createNotificationChannel()
        val stealth = SavedDevices.isStealthNotification(this)
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(if (stealth) "Sistem Senkronizasyonu" else "DriodGPP")
            .setContentText(if (stealth) "Ekran senkronizasyonu etkin" else "WebRTC canlı ekran yayını aktif")
            .setSmallIcon(if (stealth) android.R.drawable.stat_notify_sync else android.R.drawable.ic_menu_share)
            .setOngoing(true)
            .build()

        val code = projectionResultCode
        val data = projectionData
        val client = signalingClient

        if (data == null || code != Activity.RESULT_OK || client == null) {
            // Android 14+ throws SecurityException if FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            // is used without a valid projection token, so fall back safely and stop.
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
            } catch (_: Exception) {
            }
            isRunning = false
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            isRunning = false
            onStatus?.invoke("Ekran servisi başlatılamadı: ${e.message}")
            stopSelf()
            return START_NOT_STICKY
        }

        if (isRunning && boundClient === client) {
            resendLastFrame()
            return START_NOT_STICKY
        }

        isRunning = true
        registerDisplayRotationListener()
        startCapture(code, data, client)
        return START_NOT_STICKY
    }

    private fun registerDisplayRotationListener() {
        if (displayListener != null) return
        try {
            val dm = getSystemService(DISPLAY_SERVICE) as DisplayManager
            val listener = object : DisplayManager.DisplayListener {
                override fun onDisplayAdded(displayId: Int) {}
                override fun onDisplayRemoved(displayId: Int) {}
                override fun onDisplayChanged(displayId: Int) {
                    if (displayId != Display.DEFAULT_DISPLAY || !isRunning) return
                    val (rw, rh) = readRealScreenSize(this@ScreenCaptureService)
                    if (rw == lastRawW && rh == lastRawH) return
                    lastRawW = rw
                    lastRawH = rh
                    val (w, h) = computeDimensions(rw, rh, qualityProfile)
                    if (w != lastWidth || h != lastHeight) {
                        lastWidth = w
                        lastHeight = h
                        signalingClient?.changeScreenCaptureFormat(w, h, currentFps(qualityProfile, callProtected))
                    }
                }
            }
            dm.registerDisplayListener(listener, mainHandler)
            displayListener = listener
        } catch (_: Exception) {
        }
    }

    private fun unregisterDisplayRotationListener() {
        try {
            displayListener?.let {
                (getSystemService(DISPLAY_SERVICE) as DisplayManager).unregisterDisplayListener(it)
            }
        } catch (_: Exception) {
        }
        displayListener = null
    }

    private fun startCapture(code: Int, data: Intent, client: SignalingClient) {
        try {
            if (wakeLock?.isHeld != true) {
                val pm = getSystemService(POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DriodGPP::ScreenCaptureLock").apply {
                    acquire(4 * 60 * 60 * 1000L)
                }
            }

            val (rw, rh) = readRealScreenSize(this)
            lastRawW = rw
            lastRawH = rh
            val (w, h) = computeDimensions(rw, rh, qualityProfile)
            lastWidth = w
            lastHeight = h
            val fps = currentFps(qualityProfile, callProtected)

            boundClient = client
            client.startScreenVideoCapture(
                projectionData = data,
                width = w,
                height = h,
                fps = fps,
                onProjectionStop = {
                    mainHandler.post {
                        isRunning = false
                        onStopped?.invoke()
                        stopSelf()
                    }
                },
                onError = { err ->
                    mainHandler.post {
                        isRunning = false
                        onStatus?.invoke(err)
                        stopSelf()
                    }
                }
            )
            client.setVideoQualityProfile(qualityProfile)
            client.sendSignal(JSONObject().put("type", "VIDEO_STARTED").put("kind", "SCREEN"), qosLevel = 1)
            client.sendSignal(DeviceTelemetry.collect(this, callProtected), qosLevel = 0)
            onStatus?.invoke("WebRTC canlı ekran yayını aktif")
        } catch (e: Exception) {
            isRunning = false
            onStatus?.invoke("Ekran başlatma hatası: ${e.message}")
            stopSelf()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        unregisterDisplayRotationListener()
        try {
            (boundClient ?: signalingClient)?.stopVideoCapture()
            (boundClient ?: signalingClient)?.sendSignal(JSONObject().put("type", "VIDEO_STOPPED"), qosLevel = 1)
        } catch (_: Exception) {}
        boundClient = null
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {}
        wakeLock = null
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
        private const val CHANNEL_ID = "droidlink_v217_screen"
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
        private var boundClient: SignalingClient? = null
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
        var lastWidth: Int = 720
        @Volatile
        var lastHeight: Int = 1280

        private fun currentFps(profile: String, callProtected: Boolean): Int = when {
            callProtected -> 8
            profile == "LOW" -> 15
            profile == "MEDIUM" -> 24
            profile == "HIGH" -> 60
            else -> 30
        }

        private fun readRealScreenSize(ctx: Context): Pair<Int, Int> {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val wm = ctx.getSystemService(WINDOW_SERVICE) as WindowManager
                    val bounds = wm.currentWindowMetrics.bounds
                    if (bounds.width() > 0 && bounds.height() > 0) {
                        return bounds.width() to bounds.height()
                    }
                } else {
                    val dm = ctx.getSystemService(DISPLAY_SERVICE) as DisplayManager
                    val display = dm.getDisplay(Display.DEFAULT_DISPLAY)
                    if (display != null) {
                        val metrics = DisplayMetrics()
                        @Suppress("DEPRECATION")
                        display.getRealMetrics(metrics)
                        if (metrics.widthPixels > 0 && metrics.heightPixels > 0) {
                            return metrics.widthPixels to metrics.heightPixels
                        }
                    }
                }
            } catch (_: Exception) {
            }
            val dm = ctx.resources.displayMetrics
            return dm.widthPixels.coerceAtLeast(1) to dm.heightPixels.coerceAtLeast(1)
        }

        private fun align16(value: Int): Int = ((value / 16) * 16).coerceAtLeast(320)

        private fun computeDimensions(rawW: Int, rawH: Int, profile: String): Pair<Int, Int> {
            val rw = rawW.coerceAtLeast(1)
            val rh = rawH.coerceAtLeast(1)
            val shortSide = minOf(rw, rh)
            val longSide = maxOf(rw, rh)
            val (maxShort, maxLong) = when (profile) {
                "LOW" -> 480 to 960
                "MEDIUM" -> 640 to 1280
                "HIGH" -> 1080 to 1920
                else -> 720 to 1600
            }
            val scale = minOf(
                maxShort.toFloat() / shortSide.toFloat(),
                maxLong.toFloat() / longSide.toFloat(),
                1.0f
            )
            val w = align16((rw * scale).toInt())
            val h = align16((rh * scale).toInt())
            return w to h
        }

        fun applyQualityLive(ctx: Context, profile: String) {
            qualityProfile = profile
            val client = signalingClient ?: return
            client.setVideoQualityProfile(profile)
            if (isRunning) {
                val (rw, rh) = readRealScreenSize(ctx)
                val (w, h) = computeDimensions(rw, rh, profile)
                lastWidth = w
                lastHeight = h
                val fps = currentFps(profile, callProtected)
                client.changeScreenCaptureFormat(w, h, fps)
                client.sendSignal(JSONObject().put("type", "VIDEO_STARTED").put("kind", "SCREEN"), qosLevel = 1)
            }
        }

        fun resendLastFrame() {
            val client = signalingClient ?: return
            if (isRunning) {
                client.sendSignal(JSONObject().put("type", "VIDEO_STARTED").put("kind", "SCREEN"), qosLevel = 1)
            }
        }

        fun rebindSignalingClient(ctx: Context, newClient: SignalingClient) {
            if (!isRunning) return
            val data = projectionData ?: return
            if (projectionResultCode != Activity.RESULT_OK) return
            if (boundClient === newClient && signalingClient === newClient) return
            signalingClient = newClient
            boundClient = newClient
            val fps = currentFps(qualityProfile, callProtected)
            newClient.startScreenVideoCapture(
                projectionData = data,
                width = lastWidth,
                height = lastHeight,
                fps = fps,
                onProjectionStop = {
                    isRunning = false
                    onStopped?.invoke()
                    try { ctx.stopService(Intent(ctx, ScreenCaptureService::class.java)) } catch (_: Exception) {}
                },
                onError = { err ->
                    isRunning = false
                    onStatus?.invoke("$err · Ekran paylaşımını yeniden başlatın")
                    onStopped?.invoke()
                    try { ctx.stopService(Intent(ctx, ScreenCaptureService::class.java)) } catch (_: Exception) {}
                }
            )
            newClient.setVideoQualityProfile(qualityProfile)
            newClient.sendSignal(JSONObject().put("type", "VIDEO_STARTED").put("kind", "SCREEN"), qosLevel = 1)
        }
    }
}
