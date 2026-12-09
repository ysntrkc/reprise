package com.reprise.app.update

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlin.time.Instant

private val CHECKED_AT = longPreferencesKey("checked_at")
private val STATUS = stringPreferencesKey("status")
private const val UP_TO_DATE = "UP_TO_DATE"

/** The last answer, as `UP_TO_DATE`, the offered release as JSON, or nothing for unknown. */
class DataStoreUpdateStore(
    private val store: DataStore<Preferences>,
) : UpdateStore {
    override suspend fun lastCheckedAt(): Instant? = store.data.first()[CHECKED_AT]?.let(Instant::fromEpochMilliseconds)

    override suspend fun status(): UpdateStatus {
        val stored = store.data.first()[STATUS] ?: return UpdateStatus.Unknown
        if (stored == UP_TO_DATE) return UpdateStatus.UpToDate
        return runCatching { UpdateStatus.Available(Json.decodeFromString(Release.serializer(), stored)) }
            .getOrDefault(UpdateStatus.Unknown)
    }

    override suspend fun record(
        checkedAt: Instant,
        status: UpdateStatus,
    ) {
        store.edit {
            it[CHECKED_AT] = checkedAt.toEpochMilliseconds()
            when (status) {
                UpdateStatus.Unknown -> it.remove(STATUS)
                UpdateStatus.UpToDate -> it[STATUS] = UP_TO_DATE
                is UpdateStatus.Available -> it[STATUS] = Json.encodeToString(Release.serializer(), status.release)
            }
        }
    }
}
