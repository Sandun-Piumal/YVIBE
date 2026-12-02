package com.yvibe.app

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters

/** runs in the background about every 15 minutes, even when the app is closed */
class NotifWorker(c: Context, p: WorkerParameters) : Worker(c, p) {
    override fun doWork(): Result {
        val ctx = applicationContext
        Notif.init(ctx)
        if (Notif.fetch(ctx)) Notif.postNew(ctx, true)
        return Result.success()
    }
}
