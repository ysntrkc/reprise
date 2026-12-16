package com.reprise.app.settings

import com.reprise.app.data.db.PrefDao
import com.reprise.app.data.db.PrefEntity
import com.reprise.core.api.model.ReminderResponse
import com.reprise.core.balance.BalanceWindow
import com.reprise.core.session.HoldTimer
import com.reprise.core.session.RestDefaults
import com.reprise.core.session.RestTimer
import com.reprise.core.units.WeightUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

private const val EFFORT = "effort"
private const val REST_SETS = "rest.betweenSets"
private const val REST_EXERCISES = "rest.betweenExercises"
private const val REST_ALERT = "rest.sound"
private const val UNIT = "units"
private const val REST_TIMER = "restTimer"
private const val HOLD_TIMER = "holdTimer"
private const val BALANCE_WINDOW = "balanceWindow"
private const val NOTIFICATIONS_ASKED = "notifications.asked"
private const val REMINDER_SCHEDULE = "reminderSchedule"
private const val REMINDER_NOTIFY = "reminderNotify"
private const val REMINDER_PERMISSION_DENIED = "reminderPermissionDenied"
private const val BACKGROUND_THROTTLED = "background.throttled"
private const val BACKGROUND_HINT_DISMISSED = "background.hintDismissed"
private const val LAST_PERIODIC_SYNC = "background.lastPeriodicSync"
private const val BACKGROUNDED_AT = "background.backgroundedAt"
private const val REMINDER_DUE_AT = "background.reminderDueAt"

private val json = Json { ignoreUnknownKeys = true }

/**
 * Device-only settings and state, the PWA's `localStorage` keys with the same defaults and the same
 * refusals. Nothing here syncs; sign-out wipes it with every other table.
 */
class Preferences(
    private val dao: PrefDao,
) {
    private suspend fun write(
        key: String,
        value: String?,
    ) = if (value == null) dao.delete(key) else dao.put(PrefEntity(key, value))

    /** Whether the set row asks for RIR/RPE; off unless turned on. */
    val effort: Flow<Boolean> = dao.observe(EFFORT).map { it == "true" }

    suspend fun setEffort(on: Boolean) = write(EFFORT, on.toString())

    // 30 s to 5 min in quarter-minute steps; anything else is the default, "off" is Off.
    private fun rest(
        raw: String?,
        fallback: Int,
    ): Int? {
        if (raw == "off") return null
        return raw?.toIntOrNull()?.takeIf { it in 30..300 && it % 15 == 0 } ?: fallback
    }

    val restDefaults: Flow<RestDefaults> =
        combine(
            dao.observe(REST_SETS),
            dao.observe(REST_EXERCISES),
        ) { sets, exercises -> RestDefaults(rest(sets, 120), rest(exercises, 180)) }

    suspend fun setRestDefaults(defaults: RestDefaults) {
        write(REST_SETS, defaults.betweenSets?.toString() ?: "off")
        write(REST_EXERCISES, defaults.betweenExercises?.toString() ?: "off")
    }

    /** The alert at the end of a rest: on unless turned off. */
    val restAlert: Flow<Boolean> = dao.observe(REST_ALERT).map { it != "false" }

    suspend fun setRestAlert(on: Boolean) = write(REST_ALERT, on.toString())

    /** The account's unit as last read from the server; [Units] keeps it current. */
    val unit: Flow<WeightUnit> = dao.observe(UNIT).map { if (it == "lb") WeightUnit.LB else WeightUnit.KG }

    suspend fun setUnit(unit: WeightUnit) = write(UNIT, unit.label)

    val balanceWindow: Flow<BalanceWindow> =
        dao.observe(BALANCE_WINDOW).map {
            if (it == "28") BalanceWindow.TWENTY_EIGHT_DAYS else BalanceWindow.SEVEN_DAYS
        }

    suspend fun setBalanceWindow(window: BalanceWindow) = write(BALANCE_WINDOW, window.days.toString())

    /** Running (endsAt) or paused (remainingMs), never both; a malformed one is no timer. */
    val restTimer: Flow<RestTimer?> =
        dao.observe(REST_TIMER).map { raw ->
            raw?.let { runCatching { json.decodeFromString<RestTimer>(it) }.getOrNull() }?.takeIf {
                (it.endsAt == null) != (it.remainingMs == null) && (it.remainingMs ?: 0) >= 0 && it.totalMs >= 0
            }
        }

    suspend fun setRestTimer(timer: RestTimer?) = write(REST_TIMER, timer?.let { json.encodeToString(it) })

    /** The screen still checks [HoldTimer.setId] against the session's sets, as the PWA does. */
    val holdTimer: Flow<HoldTimer?> =
        dao.observe(HOLD_TIMER).map { raw ->
            raw?.let { runCatching { json.decodeFromString<HoldTimer>(it) }.getOrNull() }?.takeIf {
                it.setId.isNotEmpty() &&
                    it.startedAt >= 0
            }
        }

    suspend fun setHoldTimer(timer: HoldTimer?) = write(HOLD_TIMER, timer?.let { json.encodeToString(it) })

    /** Frame 25's notification ask has been answered, either way; it is asked once. */
    val notificationsAsked: Flow<Boolean> = dao.observe(NOTIFICATIONS_ASKED).map { it == "true" }

    suspend fun setNotificationsAsked() = write(NOTIFICATIONS_ASKED, "true")

    val reminderSchedule: Flow<ReminderResponse?> =
        dao.observe(REMINDER_SCHEDULE).map { raw ->
            raw?.let { runCatching { json.decodeFromString<ReminderResponse>(it) }.getOrNull() }
        }

    suspend fun setReminderSchedule(schedule: ReminderResponse?) =
        write(REMINDER_SCHEDULE, schedule?.let { json.encodeToString(it) })

    val reminderNotify: Flow<Boolean> = dao.observe(REMINDER_NOTIFY).map { it == "true" }

    suspend fun setReminderNotify(on: Boolean) = write(REMINDER_NOTIFY, on.toString())

    val reminderPermissionDenied: Flow<Boolean> = dao.observe(REMINDER_PERMISSION_DENIED).map { it == "true" }

    suspend fun setReminderPermissionDenied(denied: Boolean) = write(REMINDER_PERMISSION_DENIED, denied.toString())

    /** Background work was seen running late on this phone (HyperOS hint); stays set until dismissed. */
    val backgroundThrottled: Flow<Boolean> = dao.observe(BACKGROUND_THROTTLED).map { it == "true" }

    suspend fun setBackgroundThrottled() = write(BACKGROUND_THROTTLED, "true")

    val backgroundHintDismissed: Flow<Boolean> = dao.observe(BACKGROUND_HINT_DISMISSED).map { it == "true" }

    suspend fun setBackgroundHintDismissed() = write(BACKGROUND_HINT_DISMISSED, "true")

    /** Epoch millis of the last periodic sync run the system allowed. */
    val lastPeriodicSyncAt: Flow<Long?> = dao.observe(LAST_PERIODIC_SYNC).map { it?.toLongOrNull() }

    suspend fun setLastPeriodicSyncAt(millis: Long) = write(LAST_PERIODIC_SYNC, millis.toString())

    /** Epoch millis of the last time the app left the foreground. */
    val backgroundedAt: Flow<Long?> = dao.observe(BACKGROUNDED_AT).map { it?.toLongOrNull() }

    suspend fun setBackgroundedAt(millis: Long) = write(BACKGROUNDED_AT, millis.toString())

    /** Epoch millis the reminder alarm was set to fire at. */
    val reminderDueAt: Flow<Long?> = dao.observe(REMINDER_DUE_AT).map { it?.toLongOrNull() }

    suspend fun setReminderDueAt(millis: Long?) = write(REMINDER_DUE_AT, millis?.toString())

    private fun missingKey(sessionId: String) = "missingToday.$sessionId"

    // Two long-presses in quick succession each read then write the list; one at a time keeps both.
    private val missingLock = Mutex()

    /** Weights marked "Not here today" in one session; a stored non-number is dropped. */
    fun missingToday(sessionId: String): Flow<List<Double>> =
        dao.observe(missingKey(sessionId)).map { raw ->
            val array =
                raw?.let { runCatching { Json.parseToJsonElement(it) as? JsonArray }.getOrNull() }
                    ?: return@map emptyList()
            array.mapNotNull { (it as? JsonPrimitive)?.takeUnless { p -> p.isString }?.doubleOrNull }
        }

    private suspend fun writeMissing(
        sessionId: String,
        weights: List<Double>,
    ) = write(missingKey(sessionId), JsonArray(weights.map(::JsonPrimitive)).toString())

    suspend fun addMissingToday(
        sessionId: String,
        weightKg: Double,
    ) = missingLock.withLock {
        val current = missingToday(sessionId).first()
        if (weightKg !in current) writeMissing(sessionId, current + weightKg)
    }

    suspend fun restoreToday(
        sessionId: String,
        weightKg: Double,
    ) = missingLock.withLock { writeMissing(sessionId, missingToday(sessionId).first() - weightKg) }
}
