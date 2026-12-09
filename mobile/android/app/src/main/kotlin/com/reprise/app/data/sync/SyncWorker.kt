package com.reprise.app.data.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import com.reprise.app.data.api.SessionExpiredException
import kotlinx.coroutines.CancellationException

/**
 * One sync run in the background. A transient fault retries on WorkManager's backoff; a stale app or
 * an ended session does not, since no retry can fix either. Every failure but a sign-out is recorded
 * where the home screen reads it.
 */
class SyncWorker(
    context: Context,
    params: WorkerParameters,
    private val engine: SyncEngine,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        try {
            // Null means another run holds the mutex; that run does this work.
            engine.run(full = inputData.getBoolean(SyncScheduler.KEY_FULL, false))
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: SessionExpiredException) {
            Result.failure()
        } catch (e: StaleAppException) {
            engine.recordFailure(syncFailureReason(e))
            Result.failure()
        } catch (e: Exception) {
            engine.recordFailure(syncFailureReason(e))
            Result.retry()
        }
}

/** Builds [SyncWorker] with the app's engine; WorkManager's default factory cannot pass one in. */
class SyncWorkerFactory(
    private val engine: () -> SyncEngine,
) : WorkerFactory() {
    override fun createWorker(
        appContext: Context,
        workerClassName: String,
        workerParameters: WorkerParameters,
    ): ListenableWorker? =
        if (workerClassName == SyncWorker::class.java.name) SyncWorker(appContext, workerParameters, engine()) else null
}
