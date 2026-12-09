package com.reprise.app.data.sync

import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

/**
 * When sync runs: every 15 minutes (WorkManager's minimum) while a network is up, and once, expedited,
 * for "Sync now" and after sign-in. Both wait for a network, so a request made offline runs when it
 * returns.
 */
class SyncScheduler(
    private val workManager: WorkManager,
    /** Told of every "Sync now"; the app wires it to `SyncEngine.requestRun`. */
    private val onRequest: (full: Boolean) -> Unit = {},
) {
    private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun schedulePeriodic() {
        val request =
            PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(online)
                .build()
        workManager.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    fun syncNow(full: Boolean = false): OneTimeWorkRequest {
        val request =
            OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(online)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setInputData(input(full))
                .build()
        onRequest(full)
        // Repeated taps fold into the request already waiting for the network; one made while the
        // worker runs is dropped here, which is why the engine hears it first.
        workManager.enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP, request)
        return request
    }

    /** Sign-out: nothing of the previous account may sync after it. */
    fun cancelAll() {
        workManager.cancelUniqueWork(PERIODIC)
        workManager.cancelUniqueWork(NOW)
    }

    companion object {
        const val PERIODIC = "sync-periodic"
        const val NOW = "sync-now"
        const val KEY_FULL = "full"

        fun input(full: Boolean) = workDataOf(KEY_FULL to full)
    }
}
