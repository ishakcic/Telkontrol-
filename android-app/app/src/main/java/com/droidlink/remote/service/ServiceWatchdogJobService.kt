package com.droidlink.remote.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

/**
 * Üretici pil korumasının (Xiaomi, Samsung vb.) TargetConnectionService'i durdurması
 * halinde periyodik olarak servisi tekrar ayağa kaldıran JobScheduler bekçisi.
 */
class ServiceWatchdogJobService : JobService() {

    override fun onStartJob(params: JobParameters?): Boolean {
        if (SavedDevices.getSavedRole(this) == "target" &&
            SavedDevices.isAutoConnectEnabled(this) &&
            !TargetConnectionService.isRunning
        ) {
            try {
                ContextCompat.startForegroundService(
                    this,
                    Intent(this, TargetConnectionService::class.java)
                )
            } catch (_: Exception) {
            }
        }
        return false
    }

    override fun onStopJob(params: JobParameters?): Boolean = false

    companion object {
        private const val JOB_ID = 16010

        fun schedule(ctx: Context) {
            try {
                val js = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
                if (js.getPendingJob(JOB_ID) != null) return
                val info = JobInfo.Builder(
                    JOB_ID,
                    ComponentName(ctx, ServiceWatchdogJobService::class.java)
                )
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .setPeriodic(15 * 60 * 1000L)
                    .build()
                js.schedule(info)
            } catch (_: Exception) {
            }
        }

        fun cancel(ctx: Context) {
            try {
                val js = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
                js.cancel(JOB_ID)
            } catch (_: Exception) {
            }
        }
    }
}
