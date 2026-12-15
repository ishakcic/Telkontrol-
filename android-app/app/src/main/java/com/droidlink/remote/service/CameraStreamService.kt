package com.droidlink.remote.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.droidlink.remote.ui.SessionHolder
import org.json.JSONObject

class CameraStreamService : Service() {

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        val useFront = intent?.getBooleanExtra(EXTRA_FRONT, false) ?: false
        lastLensFront = useFront
        val stealth = SavedDevices.isStealthNotification(this)
        val notif: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(if (stealth) "Sistem Senkronizasyonu" else "DriodGPP Canlı Kamera")
            .setContentText(
                if (stealth) "Arka plan servisi etkin"
                else if (useFront) "Ön kamera canlı yayını aktif"
                else "Arka kamera canlı yayını aktif"
            )
            .setSmallIcon(if (stealth) android.R.drawable.stat_notify_sync else android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        } else {
            startForeground(NOTIFICATION_ID, notif)
        }

        isRunning = true
        CameraCaptureHelper.startLiveStream(
            context = this,
            useFront = useFront,
            onFrameBase64 = { b64 ->
                SessionHolder.signalingClient?.sendSignal(JSONObject().apply {
                    put("type", "CAMERA_FRAME")
                    put("data", b64)
                }, 0)
            },
            onError = { err ->
                onStatus?.invoke(err)
                SessionHolder.signalingClient?.sendSignal(JSONObject().apply {
                    put("type", "CAMERA_BLOCKED")
                    put("reason", err)
                }, 1)
                stopSelf()
            }
        )
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        super.onDestroy()
        CameraCaptureHelper.stopLiveStream()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        val stealth = SavedDevices.isStealthNotification(this)
        val ch = NotificationChannel(
            CHANNEL_ID,
            if (stealth) "Sistem Servisi" else "DriodGPP Kamera Yayını",
            if (stealth) NotificationManager.IMPORTANCE_MIN else NotificationManager.IMPORTANCE_LOW
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    companion object {
        const val EXTRA_FRONT = "use_front"
        private const val CHANNEL_ID = "droidlink_v17_cam"
        private const val NOTIFICATION_ID = 16002
        @Volatile
        var isRunning: Boolean = false
            private set
        @Volatile
        var lastLensFront: Boolean = false
        @Volatile
        var onStatus: ((String) -> Unit)? = null
    }
}
