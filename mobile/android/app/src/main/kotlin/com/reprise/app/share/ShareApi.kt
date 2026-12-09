package com.reprise.app.share

import com.reprise.app.data.api.ApiClient
import com.reprise.app.settings.OfflineException
import com.reprise.core.api.model.AcceptedShareResponse
import com.reprise.core.api.model.CreateRoutineShareRequest
import com.reprise.core.api.model.IncomingShareResponse
import com.reprise.core.api.model.Link
import com.reprise.core.api.model.OutgoingShareResponse
import com.reprise.core.api.model.RoutineShareLinkResponse
import com.reprise.core.api.model.SharedRoutinePayload
import com.reprise.core.share.isShareToken
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import java.net.URLEncoder

const val SHARE_NEEDS_CONNECTION = "Sharing needs a connection"

class ShareApi(
    private val api: ApiClient,
    private val online: Flow<Boolean>,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun sendByEmail(
        routineId: String,
        email: String,
    ) {
        create(routineId, CreateRoutineShareRequest(email = email))
    }

    suspend fun createLink(
        routineId: String,
        reusable: Boolean,
        expiresInDays: Int,
    ): RoutineShareLinkResponse =
        requireBody(
            create(routineId, CreateRoutineShareRequest(link = Link(reusable, expiresInDays))),
            RoutineShareLinkResponse.serializer(),
        )

    private suspend fun create(
        routineId: String,
        payload: CreateRoutineShareRequest,
    ): JsonElement? {
        requireOnline()
        val body = json.encodeToJsonElement(CreateRoutineShareRequest.serializer(), payload)
        return api.request("POST", "/routines/${encode(routineId)}/shares", body)
    }

    suspend fun listIncoming(): List<IncomingShareResponse> =
        allPages("/routine-shares/incoming?limit=50", IncomingShareResponse.serializer())

    suspend fun listOutgoing(routineId: String): List<OutgoingShareResponse> =
        allPages("/routine-shares/outgoing?routineId=${encode(routineId)}&limit=50", OutgoingShareResponse.serializer())

    private suspend fun <T> allPages(
        path: String,
        itemSerializer: KSerializer<T>,
    ): List<T> =
        buildList {
            var nextCursor: String? = null
            do {
                requireOnline()
                val nextPath = nextCursor?.let { "$path&cursor=${encode(it)}" } ?: path
                val page = requireBody(api.request("GET", nextPath), Page.serializer(itemSerializer))
                addAll(page.items.orEmpty())
                nextCursor = page.nextCursor.takeIf { page.hasMore == true }
            } while (nextCursor != null)
        }

    suspend fun previewIncoming(id: String): SharedRoutinePayload {
        requireOnline()
        return preview(share(id))
    }

    suspend fun previewLink(token: String): SharedRoutinePayload {
        requireOnline()
        return preview(tokenShare(token))
    }

    private suspend fun preview(path: String): SharedRoutinePayload =
        requireBody(api.request("GET", path), SharedRoutinePayload.serializer())

    suspend fun acceptIncoming(id: String): String {
        requireOnline()
        return accept(share(id))
    }

    suspend fun acceptLink(token: String): String {
        requireOnline()
        return accept(tokenShare(token))
    }

    private suspend fun accept(path: String): String {
        val body = api.request("POST", "$path/accept")
        val result =
            body?.takeUnless { it is JsonNull }?.let {
                json.decodeFromJsonElement(AcceptedShareResponse.serializer(), it)
            }
        return result?.routineId?.takeIf(String::isNotEmpty) ?: error("The server did not return the added routine.")
    }

    suspend fun declineIncoming(id: String) {
        requireOnline()
        api.request("POST", "${share(id)}/decline")
    }

    suspend fun revoke(id: String) {
        requireOnline()
        api.request("DELETE", share(id))
    }

    private suspend fun requireOnline() {
        if (!online.first()) throw OfflineException(SHARE_NEEDS_CONNECTION)
    }

    private fun <T> requireBody(
        body: JsonElement?,
        serializer: KSerializer<T>,
    ): T = json.decodeFromJsonElement(serializer, checkNotNull(body) { "The server did not return a response body." })
}

@Serializable
private data class Page<T>(
    val items: List<T>? = null,
    val hasMore: Boolean? = null,
    val nextCursor: String? = null,
)

private fun share(id: String) = "/routine-shares/${encode(id)}"

private fun tokenShare(token: String): String {
    require(isShareToken(token)) { "Invalid share link." }
    return "/routine-shares/token/$token"
}

private fun encode(value: String) = URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")
