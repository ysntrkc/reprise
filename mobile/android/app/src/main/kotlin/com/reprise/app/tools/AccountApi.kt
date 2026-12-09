package com.reprise.app.tools

import com.reprise.app.data.api.ApiClient
import com.reprise.app.data.api.decodeBody
import com.reprise.app.settings.OfflineException
import com.reprise.core.api.model.DeletionRequest
import com.reprise.core.api.model.DeletionScheduleResponse
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement

private const val ROUTE = "/account/deletion"

class AccountApi(
    private val api: ApiClient,
    private val online: Flow<Boolean>,
) {
    suspend fun requestDeletion(password: String): DeletionScheduleResponse {
        if (!online.first()) throw OfflineException("Requesting deletion needs a connection")
        return api.request("POST", ROUTE, Json.encodeToJsonElement(DeletionRequest(password))).decodeBody()
    }

    suspend fun cancelDeletion() {
        if (!online.first()) throw OfflineException("Cancelling deletion needs a connection")
        api.request("DELETE", ROUTE)
    }
}
