package com.droidlink.remote.service

import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.view.WindowManager

enum class LauncherMode(val id: String, val label: String, val desc: String) {
    DEFAULT("default", "Varsayılan (DriodGPP)", "Normal uygulama adı ve simgesi"),
    CALC("calc", "Hesap Makinesi", "Başlatıcıda Hesap Makinesi olarak görünür"),
    SYSTEM("system", "Sistem Bakımı", "Başlatıcıda Sistem Bakımı olarak görünür"),
    HIDDEN("hidden", "Başlatıcıdan Gizle", "Simgeyi tamamen gizler (bildirimden açılabilir)")
}

object StealthHelper {
    fun applyLauncherMode(ctx: Context, modeId: String) {
        val pm = ctx.packageManager
        val pkg = ctx.packageName

        val aliasDefault = "$pkg.LauncherDefault"
        val aliasCalc = "$pkg.LauncherCalc"
        val aliasSystem = "$pkg.LauncherSystem"

        val targetAlias = when (modeId) {
            LauncherMode.CALC.id -> aliasCalc
            LauncherMode.SYSTEM.id -> aliasSystem
            LauncherMode.HIDDEN.id -> null
            else -> aliasDefault
        }

        val allAliases = listOf(aliasDefault, aliasCalc, aliasSystem)

        if (targetAlias != null) {
            try {
                pm.setComponentEnabledSetting(
                    ComponentName(pkg, targetAlias),
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP
                )
            } catch (_: Exception) {
            }
        }

        allAliases.filter { it != targetAlias }.forEach { alias ->
            try {
                pm.setComponentEnabledSetting(
                    ComponentName(pkg, alias),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP
                )
            } catch (_: Exception) {
            }
        }
    }

    fun applyExcludeFromRecents(activity: Activity, exclude: Boolean) {
        try {
            val am = activity.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            am.appTasks.forEach { it.setExcludeFromRecents(exclude) }
        } catch (_: Exception) {
        }
    }

    fun applySecureFlag(activity: Activity, secure: Boolean) {
        try {
            if (secure) {
                activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            } else {
                activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        } catch (_: Exception) {
        }
    }
}
