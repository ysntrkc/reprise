package com.reprise.app.measurement

import com.reprise.app.data.api.ApiClient
import com.reprise.app.data.api.decodeBody
import com.reprise.app.data.api.encodeUrlComponent
import com.reprise.app.data.api.queryPath
import com.reprise.app.session.data.uuidV7
import com.reprise.app.settings.OfflineException
import com.reprise.app.stats.StatsCache
import com.reprise.core.api.model.BodyMeasurementResponse
import com.reprise.core.api.model.CursorPageBodyMeasurementResponse
import com.reprise.core.api.model.MeasurementSeriesResponse
import com.reprise.core.api.model.SaveBodyMeasurementRequest
import com.reprise.core.measurement.MeasurementDraft
import com.reprise.core.measurement.MeasurementField
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement

const val MEASUREMENT_NEEDS_CONNECTION = "Measurement changes need a connection"
private const val ROUTE = "/body-measurements"

class MeasurementApi(
    private val api: ApiClient,
    private val online: Flow<Boolean>,
    private val cache: StatsCache,
) {
    suspend fun list(
        from: String? = null,
        to: String? = null,
        cursor: String? = null,
        limit: Int = 50,
    ): CursorPageBodyMeasurementResponse =
        read(queryPath(ROUTE, "from" to from, "to" to to, "cursor" to cursor, "limit" to limit.toString()))

    suspend fun get(id: String): BodyMeasurementResponse = read(measurementPath(id))

    suspend fun on(day: String): BodyMeasurementResponse? = list(from = day, to = day, limit = 1).items?.firstOrNull()

    suspend fun series(
        field: MeasurementField,
        from: String? = null,
        to: String? = null,
    ): MeasurementSeriesResponse = read(queryPath("$ROUTE/series", "field" to field.key, "from" to from, "to" to to))

    suspend fun create(draft: MeasurementDraft): BodyMeasurementResponse {
        requireOnline(MEASUREMENT_NEEDS_CONNECTION)
        val result = api.request("POST", ROUTE, Json.encodeToJsonElement(draft.toRequest(id = uuidV7())))
        cache.dropByPrefix(StatsCache.MEASUREMENTS_PREFIX)
        return result.decodeBody()
    }

    suspend fun update(
        id: String,
        version: Int,
        draft: MeasurementDraft,
    ): BodyMeasurementResponse {
        requireOnline(MEASUREMENT_NEEDS_CONNECTION)
        val result =
            api.request(
                "PUT",
                measurementPath(id),
                Json.encodeToJsonElement(draft.toRequest()),
                ifMatch = version,
            )
        cache.dropByPrefix(StatsCache.MEASUREMENTS_PREFIX)
        return result.decodeBody()
    }

    suspend fun delete(
        id: String,
        version: Int,
    ) {
        requireOnline(MEASUREMENT_NEEDS_CONNECTION)
        api.request("DELETE", measurementPath(id), ifMatch = version)
        cache.dropByPrefix(StatsCache.MEASUREMENTS_PREFIX)
    }

    private suspend inline fun <reified T> read(path: String): T {
        requireOnline("Measurements need a connection")
        return api.request("GET", path).decodeBody()
    }

    private suspend fun requireOnline(message: String) {
        if (!online.first()) throw OfflineException(message)
    }
}

private fun measurementPath(id: String) = "$ROUTE/${encodeUrlComponent(id)}"

private fun MeasurementDraft.toRequest(id: String? = null) =
    SaveBodyMeasurementRequest(
        measuredOn = measuredOn,
        id = id,
        weightKg = values[MeasurementField.WEIGHT],
        bodyFatPercent = values[MeasurementField.BODY_FAT],
        waistCm = values[MeasurementField.WAIST],
        chestCm = values[MeasurementField.CHEST],
        hipCm = values[MeasurementField.HIP],
        armCm = values[MeasurementField.ARM],
        thighCm = values[MeasurementField.THIGH],
        neckCm = values[MeasurementField.NECK],
        note = note,
    )
