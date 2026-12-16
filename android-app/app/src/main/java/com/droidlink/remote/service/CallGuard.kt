package com.droidlink.remote.service

import android.content.Context
import android.media.AudioManager
import android.telephony.TelephonyManager
import com.droidlink.remote.ui.SessionHolder

object CallGuard {
    fun isInCall(ctx: Context): Boolean {
        val telephonyInCall = try {
            val tm = ctx.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
            @Suppress("DEPRECATION")
            val state = tm.callState
            state == TelephonyManager.CALL_STATE_OFFHOOK || state == TelephonyManager.CALL_STATE_RINGING
        } catch (_: Exception) {
            false
        }

        val audioInCall = try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val mode = am.mode
            val ownWebRtcActive = SessionHolder.signalingClient?.isAudioStreamActive() == true
            mode == AudioManager.MODE_IN_CALL || (mode == AudioManager.MODE_IN_COMMUNICATION && !ownWebRtcActive)
        } catch (_: Exception) {
            false
        }

        return telephonyInCall || audioInCall || NotificationMirrorService.inCallNotification
    }
}
