package com.reprise.app.stats

import com.reprise.app.data.api.ApiClient
import com.reprise.app.data.api.decodeBody
import com.reprise.app.data.api.queryPath
import com.reprise.app.settings.OfflineException
import com.reprise.core.api.model.PersonalRecordResponse
import com.reprise.core.api.model.PersonalRecordsResponse
import com.reprise.core.api.model.ProgressionResponse
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

class StatsApi(
    private val api: ApiClient,
    private val online: Flow<Boolean>,
) {
    suspend fun records(exerciseId: String? = null): List<PersonalRecordResponse> =
        get<PersonalRecordsResponse>(
            queryPath("/analytics/personal-records", "exerciseId" to exerciseId),
        ).items.orEmpty()

    suspend fun progression(
        exerciseId: String,
        metric: ProgressionResponse.Metric,
        from: String? = null,
        to: String? = null,
    ): ProgressionResponse =
        get(
            queryPath(
                "/analytics/progression",
                "exerciseId" to exerciseId,
                "metric" to metric.value,
                "from" to from,
                "to" to to,
            ),
        )

    private suspend inline fun <reified T> get(path: String): T {
        if (!online.first()) throw OfflineException("Stats need a connection")
        return api.request("GET", path).decodeBody()
    }
}
