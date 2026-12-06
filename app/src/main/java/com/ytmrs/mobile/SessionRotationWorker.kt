package com.ytmrs.mobile

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/**
 * Rotates the stored YouTube session from the background, so the cookies stay fresh even
 * when the app has not been opened for days. A failed rotation asks WorkManager for a
 * retry (its exponential backoff); a session that is already gone is left for the account
 * banner instead of being retried forever.
 */
class SessionRotationWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? YtmApp ?: return Result.success()
        if (!app.session.signedIn) return Result.success()
        val renewed = app.repository.keepSessionAlive()
        return if (renewed || !app.session.signedIn) Result.success() else Result.retry()
    }
}
