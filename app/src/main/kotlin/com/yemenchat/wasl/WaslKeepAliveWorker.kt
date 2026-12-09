package com.yemenchat.wasl

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

class WaslKeepAliveWorker(
    appContext: Context,
    params: WorkerParameters
) : Worker(appContext, params) {

    override fun doWork(): Result {
        if (WaslPrefs.isBgNotifEnabled(applicationContext) &&
            WaslPrefs.getUid(applicationContext).isNotBlank()
        ) {
            WaslBackgroundService.syncServiceState(applicationContext)
        }
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "wasl_keep_alive_worker"

        fun schedule(ctx: Context) {
            val req = PeriodicWorkRequestBuilder<WaslKeepAliveWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(ctx.applicationContext).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                req
            )
        }
    }
}
