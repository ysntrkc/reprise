package com.reprise.app.update

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.time.Instant

class DataStoreUpdateStoreTest {
    @get:Rule val folder = TemporaryFolder()

    private fun reopen(block: suspend (DataStoreUpdateStore) -> Unit) {
        // One DataStore per file and per scope; a second one plays the part of a cold start.
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val store =
            PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { folder.root.resolve("update.preferences_pb") },
            )
        runBlocking {
            block(DataStoreUpdateStore(store))
            // Joined, not just cancelled: the file stays claimed until the old store's scope completes.
            scope.coroutineContext.job.cancelAndJoin()
        }
    }

    @Test
    fun should_rememberEachAnswer_when_readAfterARestart() {
        val release = Release("0.2.0", "Notes.", "https://example.invalid/a.apk", 3, "a".repeat(64))
        for (status in listOf(UpdateStatus.Available(release), UpdateStatus.UpToDate, UpdateStatus.Unknown)) {
            // Given
            reopen { it.record(Instant.parse("2026-11-13T09:00:00Z"), status) }

            // When / Then
            reopen {
                assertEquals(Instant.parse("2026-11-13T09:00:00Z"), it.lastCheckedAt())
                assertEquals(status, it.status())
            }
        }
    }

    @Test
    fun should_knowNothing_when_neverChecked() {
        reopen {
            // Given / When / Then
            assertEquals(null, it.lastCheckedAt())
            assertEquals(UpdateStatus.Unknown, it.status())
        }
    }
}
