package com.droidlink.remote.service

import android.content.Context
import android.media.AudioManager

object CallGuard {
    fun isInCall(ctx: Context): Boolean {
        val audioInCall = try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_IN_COMMUNICATION
        } catch (_: Exception) {
            false
        }
        return audioInCall || NotificationMirrorService.inCallNotification
    }
}
