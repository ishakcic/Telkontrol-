package com.droidlink.remote.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            if (SavedDevices.getSavedRole(context) == "target" && SavedDevices.isAutoConnectEnabled(context)) {
                try {
                    ContextCompat.startForegroundService(
                        context,
                        Intent(context, TargetConnectionService::class.java)
                    )
                } catch (_: Exception) {
                }
            }
        }
    }
}
