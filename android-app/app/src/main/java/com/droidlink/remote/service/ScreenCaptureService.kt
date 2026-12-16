package com.droidlink.remote.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.droidlink.remote.network.SignalingClient
import org.json.JSONObject

class ScreenCaptureService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createNotificationChannel()
        val stealth = SavedDevices.isStealthNotification(this)
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(if (stealth) "Sistem Senkronizasyonu" else "DriodGPP")
            .setContentText(if (stealth) "Ekran senkronizasyonu etkin" else "WebRTC canlı ekran yayını aktif")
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

    private fun currentDimensions(): Pair<Int, Int> {
        val metrics = resources.displayMetrics
        return computeDimensions(metrics.widthPixels, metrics.heightPixels, qualityProfile)
    }

    private fun startCapture() {
        try {
            val code = projectionResultCode
            val data = projectionData
            val client = signalingClient
            if (data == null || code != Activity.RESULT_OK || client == null) {
                isRunning = false
                stopSelf()
                return
            }

            val pm = getSystemService(POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DriodGPP::ScreenCaptureLock").apply {
                acquire(4 * 60 * 60 * 1000L)
            }

            val (w, h) = currentDimensions()
            lastWidth = w
            lastHeight = h
            val fps = when {
                callProtected -> 8
                qualityProfile == "LOW" -> 15
                qualityProfile == "MEDIUM" -> 24
                qualityProfile == "HIGH" -> 60
                else -> 30
            }

            client.startScreenVideoCapture(
                projectionData = data,
                width = w,
                height = h,
                fps = fps,
                onProjectionStop = {
                    isRunning = false
                    onStopped?.invoke()
                    stopSelf()
                },
                onError = { err ->
                    isRunning = false
                    onStatus?.invoke(err)
                    stopSelf()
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
        try {
            signalingClient?.stopVideoCapture()
            signalingClient?.sendSignal(JSONObject().put("type", "VIDEO_STOPPED"), qosLevel = 1)
        } catch (_: Exception) {}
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
        var lastWidth: Int = 540
        @Volatile
        var lastHeight: Int = 960

        private fun computeDimensions(rawW: Int, rawH: Int, profile: String): Pair<Int, Int> {
            val rw = rawW.coerceAtLeast(1)
            val rh = rawH.coerceAtLeast(1)
            val isLandscape = rw > rh
            val baseShort = when (profile) {
                "LOW" -> 480
                "MEDIUM" -> 640
                "HIGH" -> 1080
                else -> 720
            }
            return if (isLandscape) {
                val w = ((rw.toFloat() / rh.toFloat()) * baseShort).toInt().coerceIn(640, 1920) and 0xFFFE
                w to baseShort
            } else {
                val h = ((rh.toFloat() / rw.toFloat()) * baseShort).toInt().coerceIn(640, 1920) and 0xFFFE
                baseShort to h
            }
        }

        fun applyQualityLive(ctx: android.content.Context, profile: String) {
            qualityProfile = profile
            val client = signalingClient ?: return
            client.setVideoQualityProfile(profile)
            if (isRunning) {
                val dm = ctx.resources.displayMetrics
                val (w, h) = computeDimensions(dm.widthPixels, dm.heightPixels, profile)
                lastWidth = w
                lastHeight = h
                val fps = when {
                    callProtected -> 8
                    profile == "LOW" -> 15
                    profile == "MEDIUM" -> 24
                    profile == "HIGH" -> 60
                    else -> 30
                }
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

        fun rebindSignalingClient(newClient: SignalingClient) {
            if (!isRunning) return
            val data = projectionData ?: return
            if (projectionResultCode != Activity.RESULT_OK) return
            if (signalingClient === newClient) return
            signalingClient = newClient
            val fps = when {
                callProtected -> 8
                qualityProfile == "LOW" -> 15
                qualityProfile == "MEDIUM" -> 24
                qualityProfile == "HIGH" -> 60
                else -> 30
            }
            newClient.startScreenVideoCapture(
                projectionData = data,
                width = lastWidth,
                height = lastHeight,
                fps = fps,
                onProjectionStop = {
                    isRunning = false
                    onStopped?.invoke()
                },
                onError = { err ->
                    isRunning = false
                    onStatus?.invoke(err)
                }
            )
            newClient.setVideoQualityProfile(qualityProfile)
            newClient.sendSignal(JSONObject().put("type", "VIDEO_STARTED").put("kind", "SCREEN"), qosLevel = 1)
        }
    }
}
