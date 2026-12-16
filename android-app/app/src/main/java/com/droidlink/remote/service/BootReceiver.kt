package com.droidlink.remote.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import androidx.core.content.ContextCompat

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_LOCKED_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == "android.intent.action.QUICKBOOT_POWERON" ||
            action == "com.htc.intent.action.QUICKBOOT_POWERON"
        ) {
            val um = context.getSystemService(Context.USER_SERVICE) as? UserManager
            if (um != null && !um.isUserUnlocked) return
            if (SavedDevices.getSavedRole(context) == "target" && SavedDevices.isAutoConnectEnabled(context)) {
                ServiceWatchdogJobService.schedule(context)
                ServiceWatchdogJobService.scheduleOnNetwork(context)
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
