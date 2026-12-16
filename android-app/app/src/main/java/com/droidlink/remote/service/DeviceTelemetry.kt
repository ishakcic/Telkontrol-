package com.droidlink.remote.service

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import org.json.JSONObject

object DeviceTelemetry {
    fun collect(ctx: Context, callProtected: Boolean): JSONObject {
        val level = try {
            val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        } catch (_: Exception) {
            -1
        }
        val charging = try {
            val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            bm.isCharging
        } catch (_: Exception) {
            false
        }
        val tempC = try {
            val batIntent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val tempTenths = batIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
            if (tempTenths > 0) tempTenths / 10.0 else -1.0
        } catch (_: Exception) {
            -1.0
        }
        val ramFreeMb = try {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            mi.availMem / (1024L * 1024L)
        } catch (_: Exception) {
            -1L
        }
        val storageFreeGb = try {
            val stat = StatFs(Environment.getDataDirectory().path)
            stat.availableBytes / (1024.0 * 1024.0 * 1024.0)
        } catch (_: Exception) {
            -1.0
        }
        val netType = try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            when {
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "Wi-Fi"
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "Mobil"
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "Ethernet"
                else -> "Ağ"
            }
        } catch (_: Exception) {
            "Ağ"
        }

        return JSONObject().apply {
            put("type", "TELEMETRY")
            if (level >= 0) put("battery", level)
            put("charging", charging)
            if (tempC > 0) put("tempC", tempC)
            if (ramFreeMb >= 0) put("ramFreeMb", ramFreeMb)
            if (storageFreeGb >= 0) put("storageFreeGb", storageFreeGb)
            put("netType", netType)
            put("callProtected", callProtected)
            put("screenSharing", ScreenCaptureService.isRunning)
            put("cameraStreaming", CameraStreamService.isRunning)
        }
    }
}
