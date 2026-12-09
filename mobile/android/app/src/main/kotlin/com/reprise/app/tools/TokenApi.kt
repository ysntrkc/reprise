package com.reprise.app.tools

import com.reprise.app.data.api.ApiClient
import com.reprise.app.data.api.decodeBody
import com.reprise.app.data.api.encodeUrlComponent
import com.reprise.app.settings.OfflineException
import com.reprise.core.api.model.ApiTokenResponse
import com.reprise.core.api.model.CreateApiTokenRequest
import com.reprise.core.api.model.CreatedApiTokenResponse
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement

private const val ROUTE = "/api-tokens"

class TokenApi(
    private val api: ApiClient,
    private val online: Flow<Boolean>,
) {
    suspend fun list(): List<ApiTokenResponse> {
        if (!online.first()) throw OfflineException("The token list needs a connection.")
        return api.request("GET", ROUTE).decodeBody()
    }

    suspend fun create(draft: CreateApiTokenRequest): CreatedApiTokenResponse {
        requireOnline()
        return api.request("POST", ROUTE, Json.encodeToJsonElement(draft)).decodeOneTimeSecret()
    }

    suspend fun revoke(id: String) {
        requireOnline()
        api.request("DELETE", "$ROUTE/${encodeUrlComponent(id)}")
    }

    private suspend fun requireOnline() {
        if (!online.first()) throw OfflineException("API token changes need a connection")
    }
}
