package com.reprise.app.settings

import com.reprise.app.data.api.ApiClient
import com.reprise.core.units.WeightUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** An online-only action asked for offline; [message] is the PWA's wording. */
class OfflineException(
    message: String,
) : Exception(message)

/** The account's unit system: read after each pull, changed online only (`PATCH /users/me`). */
class Units(
    private val api: ApiClient,
    private val prefs: Preferences,
    private val online: Flow<Boolean>,
) {
    private val heldDeletionSchedule = MutableStateFlow<String?>(null)
    val deletionScheduledFor = heldDeletionSchedule.asStateFlow()

    /** The role the last profile read carried; false until one has, as the PWA's session `user.role`. */
    private val heldAdmin = MutableStateFlow(false)
    val isAdmin = heldAdmin.asStateFlow()
    private var profileGeneration = 0L
    private var deletionRevision = 0L

    /** Sign-out and session expiry: nothing read from the old profile may outlive it. */
    @Synchronized
    internal fun clearDeletionSchedule() {
        profileGeneration++
        heldDeletionSchedule.value = null
        heldAdmin.value = false
    }

    /** A local account change wins over any earlier profile request still in flight. */
    internal suspend fun changeDeletionSchedule(change: suspend () -> String?) {
        val generation = synchronized(this) { profileGeneration }
        val schedule = change()
        synchronized(this) {
            if (profileGeneration == generation) {
                deletionRevision++
                heldDeletionSchedule.value = schedule
            }
        }
    }

    /** A profile without the unit field keeps the unit already known. */
    suspend fun refresh() {
        val (generation, revision) = synchronized(this) { profileGeneration to deletionRevision }
        val profile = api.request("GET", "/users/me") as? JsonObject
        val system = (profile?.get("unitSystem") as? JsonPrimitive)?.content
        val deletionSchedule =
            (profile?.get("deletionScheduledFor") as? JsonPrimitive)?.takeIf { it.isString }?.content
        val admin = (profile?.get("role") as? JsonPrimitive)?.takeIf { it.isString }?.content == "ADMIN"
        synchronized(this) {
            if (profileGeneration == generation) {
                if (deletionRevision == revision) heldDeletionSchedule.value = deletionSchedule
                heldAdmin.value = admin
            }
        }
        when (system) {
            "IMPERIAL" -> prefs.setUnit(WeightUnit.LB)
            "METRIC" -> prefs.setUnit(WeightUnit.KG)
        }
    }

    suspend fun change(unit: WeightUnit) {
        if (!online.first()) throw OfflineException("Needs a connection")
        val system = if (unit == WeightUnit.LB) "IMPERIAL" else "METRIC"
        api.request("PATCH", "/users/me", buildJsonObject { put("unitSystem", system) })
        prefs.setUnit(unit)
    }
}
