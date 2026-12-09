package com.reprise.app.data.db

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import com.reprise.core.sync.OutboxMutation
import com.reprise.core.sync.SyncOperation
import kotlinx.coroutines.job
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowLooper

fun inMemoryDb(): RepriseDatabase =
    Room
        .inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), RepriseDatabase::class.java)
        .allowMainThreadQueries()
        .build()

/**
 * Cancels the view model's scope and waits until every child has finished, so a mirror read still
 * running on another dispatcher never meets a closed database. Cancelling alone returns at once. The
 * main looper is idled while waiting, since a child resumed on Main finishes only there.
 */
fun ViewModel.stop() {
    val job = viewModelScope.coroutineContext.job
    job.cancel()
    val deadline = System.currentTimeMillis() + 10_000
    while (!job.isCompleted) {
        check(System.currentTimeMillis() < deadline) { "The view model's work did not stop" }
        ShadowLooper.idleMainLooper()
        Thread.sleep(1)
    }
}

fun mutation(
    entityId: String = "r1",
    entityType: String = "ROUTINE",
    operation: SyncOperation = SyncOperation.UPSERT,
    baseVersion: Int? = 2,
    queuedAt: String = "2026-08-26T10:00:00Z",
    clientUpdatedAt: String = "2026-08-26T10:00:00Z",
    name: String? = "first",
    waitingOn: String? = null,
) = OutboxMutation(
    entityType = entityType,
    entityId = entityId,
    operation = operation,
    baseVersion = baseVersion,
    clientUpdatedAt = clientUpdatedAt,
    payload = name?.let { n -> buildJsonObject { put("name", n) } },
    queuedAt = queuedAt,
    waitingOn = waitingOn,
)
