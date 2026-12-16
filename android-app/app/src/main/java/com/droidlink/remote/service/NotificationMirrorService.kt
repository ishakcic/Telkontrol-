package com.droidlink.remote.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.droidlink.remote.ui.SessionHolder
import org.json.JSONObject

class NotificationMirrorService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        connected = true
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        connected = false
        inCallNotification = false
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (isCallNotification(sbn)) {
            inCallNotification = false
        }
    }

    private fun isCallNotification(sbn: StatusBarNotification): Boolean {
        val cat = sbn.notification?.category
        val ongoing = (sbn.notification?.flags ?: 0) and Notification.FLAG_ONGOING_EVENT != 0
        if (cat == Notification.CATEGORY_CALL && ongoing) return true
        val pkg = sbn.packageName
        if (ongoing && (pkg == "com.whatsapp" || pkg == "com.whatsapp.w4b" || pkg == "org.telegram.messenger")) {
            val extras = sbn.notification?.extras ?: return false
            val txt = (extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: "").lowercase()
            val title = (extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: "").lowercase()
            if ("devam eden" in txt || "ongoing" in txt || "görüntülü arama" in txt || "sesli arama" in txt ||
                "video call" in txt || "voice call" in txt || "gelen arama" in title || "incoming call" in title
            ) {
                return true
            }
        }
        return false
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val isCall = isCallNotification(sbn)
        if (isCall) {
            inCallNotification = true
            inCallNotificationAt = System.currentTimeMillis()
        }
        if (sbn.packageName == packageName) return

        val notif = sbn.notification ?: return
        val flags = notif.flags
        val isOngoing = (flags and Notification.FLAG_ONGOING_EVENT) != 0 ||
            (flags and Notification.FLAG_FOREGROUND_SERVICE) != 0 ||
            (flags and Notification.FLAG_NO_CLEAR) != 0
        val cat = notif.category
        val isSystemOrProgress = cat == Notification.CATEGORY_PROGRESS ||
            cat == Notification.CATEGORY_SERVICE ||
            cat == Notification.CATEGORY_SYSTEM ||
            cat == Notification.CATEGORY_TRANSPORT

        // VPN hız sayacı, indirme çubuğu, medya oynatıcı gibi sürekli güncellenen bildirimleri spam olmaması için atla
        if (!isCall && (isOngoing || isSystemOrProgress)) return

        val client = SessionHolder.signalingClient ?: return
        val extras = notif.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (title.isEmpty() && text.isEmpty()) return

        val appLabel = try {
            val ai = packageManager.getApplicationInfo(sbn.packageName, 0)
            packageManager.getApplicationLabel(ai).toString()
        } catch (_: Exception) {
            sbn.packageName.substringAfterLast('.')
        }

        client.sendSignal(JSONObject().apply {
            put("type", "NOTIF_PUSH")
            put("key", sbn.key ?: "${sbn.packageName}:${sbn.id}")
            put("app", appLabel)
            put("title", title.take(80))
            put("text", text.take(160))
        }, qosLevel = 0)
    }

    companion object {
        @Volatile
        var connected: Boolean = false
        @Volatile
        var inCallNotification: Boolean = false
        @Volatile
        var inCallNotificationAt: Long = 0L
    }
}
