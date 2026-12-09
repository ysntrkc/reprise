package com.reprise.app.reminder

import com.reprise.app.data.api.ApiClient
import com.reprise.app.data.api.ProblemException
import com.reprise.app.data.api.decodeBody
import com.reprise.app.data.api.encodeUrlComponent
import com.reprise.app.settings.OfflineException
import com.reprise.core.api.model.ReminderRequest
import com.reprise.core.api.model.ReminderResponse
import com.reprise.core.api.model.SubscriptionSummaryResponse
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement

private const val ROUTE = "/notifications/reminders"
private const val SUBSCRIPTIONS = "/notifications/subscriptions"
internal const val REMINDER_NEEDS_CONNECTION = "Reminder changes need a connection"

class ReminderApi(
    private val api: ApiClient,
    private val online: Flow<Boolean>,
) {
    suspend fun list(): List<ReminderResponse> {
        requireOnline()
        return api.request("GET", ROUTE).decodeBody()
    }

    suspend fun listSubscriptions(): List<SubscriptionSummaryResponse> {
        requireOnline()
        return api.request("GET", SUBSCRIPTIONS).decodeBody()
    }

    suspend fun deleteSubscription(id: String) {
        requireOnline()
        api.request("DELETE", "$SUBSCRIPTIONS/${encodeUrlComponent(id)}")
    }

    suspend fun create(draft: ReminderRequest): ReminderResponse {
        requireOnline()
        return try {
            api.request("POST", ROUTE, Json.encodeToJsonElement(draft.copy(enabled = true))).decodeBody()
        } catch (conflict: ProblemException) {
            if (conflict.problem.status != 409) throw conflict
            val id = list().firstOrNull()?.id ?: throw conflict
            update(id, ReminderRequest(enabled = true))
        }
    }

    suspend fun update(
        id: String,
        patch: ReminderRequest,
    ): ReminderResponse {
        requireOnline()
        return api.request("PATCH", reminderPath(id), Json.encodeToJsonElement(patch)).decodeBody()
    }

    /** The zone the server schedules reminders in; the PWA's `fetchAccountTimeZone`. */
    suspend fun accountTimeZone(): String? {
        requireOnline()
        val profile = api.request("GET", "/users/me") as? JsonObject
        return (profile?.get("timezone") as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() }?.content
    }

    suspend fun delete(id: String) {
        requireOnline()
        api.request("DELETE", reminderPath(id))
    }

    private suspend fun requireOnline() {
        if (!online.first()) throw OfflineException(REMINDER_NEEDS_CONNECTION)
    }
}

private fun reminderPath(id: String) = "$ROUTE/${encodeUrlComponent(id)}"
