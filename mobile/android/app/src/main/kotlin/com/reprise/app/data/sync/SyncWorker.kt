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
    /** Told when the periodic request ran, even if the run then fails: the system let it start. */
    private val onPeriodicRun: suspend () -> Unit = {},
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        // "Sync now" and sign-in always carry [SyncScheduler.KEY_FULL]; the periodic request never does.
        if (!inputData.keyValueMap.containsKey(SyncScheduler.KEY_FULL)) noteQuietly()
        return run()
    }

    private suspend fun noteQuietly() {
        try {
            onPeriodicRun()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A note about lateness must never fail the sync it describes.
        }
    }

    private suspend fun run(): Result =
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
    private val onPeriodicRun: suspend () -> Unit = {},
) : WorkerFactory() {
    override fun createWorker(
        appContext: Context,
        workerClassName: String,
        workerParameters: WorkerParameters,
    ): ListenableWorker? =
        if (workerClassName ==
            SyncWorker::class.java.name
        ) {
            SyncWorker(appContext, workerParameters, engine(), onPeriodicRun)
        } else {
            null
        }
}
