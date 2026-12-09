package com.reprise.app.tools

import com.reprise.app.data.api.ApiClient
import com.reprise.app.data.api.decodeBody
import com.reprise.app.data.api.encodeUrlComponent
import com.reprise.app.settings.OfflineException
import com.reprise.core.api.model.GrantResponse
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

private const val ROUTE = "/oauth/grants"

class GrantApi(
    private val api: ApiClient,
    private val online: Flow<Boolean>,
) {
    suspend fun list(): List<GrantResponse> {
        if (!online.first()) throw OfflineException("The list of assistants needs a connection.")
        return api.request("GET", ROUTE).decodeBody()
    }

    suspend fun revoke(id: String) {
        if (!online.first()) throw OfflineException("Connecting an assistant needs a connection")
        api.request("DELETE", "$ROUTE/${encodeUrlComponent(id)}")
    }
}
