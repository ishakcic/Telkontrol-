package com.droidlink.remote.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.droidlink.remote.ui.MainActivity

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            if (SavedDevices.getSavedRole(context) == "target" && SavedDevices.isAutoConnectEnabled(context)) {
                try {
                    val launch = Intent(context, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        putExtra("auto_bg_connect", true)
                    }
                    context.startActivity(launch)
                } catch (_: Exception) {
                }
            }
        }
    }
}
