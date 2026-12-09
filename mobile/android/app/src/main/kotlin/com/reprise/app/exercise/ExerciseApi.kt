package com.reprise.app.exercise

import com.reprise.app.data.api.ApiClient
import com.reprise.app.settings.OfflineException
import com.reprise.core.exercise.ExerciseDraft
import com.reprise.core.exercise.createBody
import com.reprise.core.exercise.updateBody
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Custom exercise writes go straight to REST. Only the sync pull writes to the mirror. */
class ExerciseApi(
    private val api: ApiClient,
    private val online: Flow<Boolean>,
    private val pullAfterWrite: suspend () -> Unit,
) {
    suspend fun create(
        id: String,
        draft: ExerciseDraft,
    ) {
        requireOnline()
        api.request("POST", "/exercises", JsonObject(createBody(draft) + ("id" to JsonPrimitive(id))))
        pullAfterWrite()
    }

    suspend fun update(
        id: String,
        draft: ExerciseDraft,
        version: Int,
    ) {
        requireOnline()
        api.request("PATCH", "/exercises/$id", updateBody(draft), ifMatch = version)
        pullAfterWrite()
    }

    suspend fun delete(
        id: String,
        version: Int,
    ) {
        requireOnline()
        api.request("DELETE", "/exercises/$id", ifMatch = version)
        pullAfterWrite()
    }

    private suspend fun requireOnline() {
        if (!online.first()) throw OfflineException(EXERCISE_NEEDS_CONNECTION)
    }
}

const val EXERCISE_NEEDS_CONNECTION = "Exercise changes need a connection"
