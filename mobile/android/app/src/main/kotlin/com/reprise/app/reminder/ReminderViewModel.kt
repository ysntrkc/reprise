package com.reprise.app.reminder

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reprise.app.data.api.ProblemException
import com.reprise.app.settings.OfflineException
import com.reprise.app.settings.Preferences
import com.reprise.core.api.model.ReminderRequest
import com.reprise.core.api.model.ReminderResponse
import com.reprise.core.api.model.SubscriptionSummaryResponse
import com.reprise.core.reminder.toggleDay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalTime
import java.time.format.DateTimeParseException
import java.util.Locale

const val KEEP_A_DAY = "Keep at least one day."
const val REMINDER_SENT = "Sent."

/** What the PWA starts a first reminder as: three training days and an evening hour. */
private val DEFAULT_DAYS = listOf(1, 3, 5)
private const val DEFAULT_TIME = "18:00"
private const val SAVE_FAILED = "That could not be saved."
private const val READ_FAILED = "The reminder could not be loaded."

/**
 * What the Reminders screen draws. [reminder] is the phone's copy of the last schedule it read, which
 * the screen edits and the alarm follows; [read] says whether a read has answered since this screen
 * opened, so a null [reminder] after one means the account has none.
 */
data class ReminderState(
    val online: Boolean,
    val reminder: ReminderResponse?,
    val read: Boolean,
    val readFailure: String?,
    val setupMissing: Boolean,
    val busy: Boolean,
    val failure: String?,
    /** This phone's own switch, and the permission it needs: nothing posts without both. */
    val deviceOn: Boolean,
    val blocked: Boolean,
    val testNote: String,
    val subscriptions: List<SubscriptionSummaryResponse>,
    val removingBrowser: Boolean,
    val browserFailure: String?,
)

private data class Local(
    val read: Boolean = false,
    val readFailure: String? = null,
    val setupMissing: Boolean = false,
    val busy: Boolean = false,
    val failure: String? = null,
    val testNote: String = "",
    val refused: Boolean = false,
    val subscriptions: List<SubscriptionSummaryResponse> = emptyList(),
    val removingBrowser: Boolean = false,
    val browserFailure: String? = null,
)

/**
 * `web/src/features/reminder/RemindersSection.tsx` for the phone: the schedule is the account's and is
 * edited online only; the phone's own switch and permission are its own. Every schedule that comes back
 * from the server goes to [ReminderScheduler.onScheduleRead], which keeps the copy and the alarm.
 */
class ReminderViewModel(
    private val api: ReminderApi,
    private val prefs: Preferences,
    private val scheduler: ReminderScheduler,
    private val online: Flow<Boolean>,
    private val permissionGranted: () -> Boolean,
    /** Posts the reminder notification here and now, through the same code the alarm uses. */
    private val postTest: () -> Unit,
    private val deviceZone: () -> String,
) : ViewModel() {
    private val scheduleLock = Mutex()
    private val browserLock = Mutex()
    private val local = MutableStateFlow(Local())
    private val permission = MutableStateFlow(permissionGranted())

    val state: StateFlow<ReminderState?> =
        combine(
            combine(local, permission, online, ::Triple),
            combine(prefs.reminderSchedule, prefs.reminderNotify, prefs.reminderPermissionDenied, ::Triple),
        ) { (own, granted, isOnline), (schedule, notify, denied) ->
            ReminderState(
                online = isOnline,
                reminder = schedule,
                read = own.read,
                readFailure = own.readFailure,
                setupMissing = own.setupMissing,
                busy = own.busy,
                failure = own.failure,
                deviceOn = notify && granted,
                blocked = !granted && (own.refused || denied || notify),
                testNote = own.testNote,
                subscriptions = if (isOnline) own.subscriptions else emptyList(),
                removingBrowser = own.removingBrowser,
                browserFailure = own.browserFailure,
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    init {
        // On opening, and again when the connection returns.
        viewModelScope.launch {
            online.collectLatest { connected ->
                local.update { it.copy(read = false) }
                if (connected) scheduleLock.withLock { read() }
            }
        }
        viewModelScope.launch {
            online.collectLatest { connected ->
                local.update { it.copy(subscriptions = emptyList(), browserFailure = null) }
                if (connected) browserLock.withLock { readBrowsers() }
            }
        }
    }

    private suspend fun readBrowsers() {
        val subscriptions =
            try {
                api.listSubscriptions()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
        local.update { it.copy(subscriptions = subscriptions) }
    }

    fun removeBrowser(id: String) {
        val current = local.value
        if (state.value?.online != true || current.removingBrowser || current.subscriptions.none { it.id == id }) return
        local.update { it.copy(removingBrowser = true, browserFailure = null) }
        viewModelScope.launch {
            try {
                browserLock.withLock {
                    api.deleteSubscription(id)
                    readBrowsers()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: OfflineException) {
                // The section is hidden offline.
            } catch (caught: Exception) {
                local.update { it.copy(browserFailure = caught.failureText()) }
            } finally {
                local.update { it.copy(removingBrowser = false) }
            }
        }
    }

    private suspend fun read() {
        try {
            scheduler.onScheduleRead(api.list().firstOrNull())
            local.update { it.copy(read = true, readFailure = null, setupMissing = false) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: OfflineException) {
            // The connection went between the check and the read; the offline sentence is already up.
        } catch (caught: Exception) {
            val disabled = caught.isFeatureDisabled()
            local.update {
                it.copy(readFailure = if (disabled) null else caught.message ?: READ_FAILED, setupMissing = disabled)
            }
        }
    }

    fun setWeekly(next: Boolean) =
        edit { current ->
            val id = current?.id
            when {
                id != null -> api.update(id, ReminderRequest(enabled = next))
                next -> api.create(ReminderRequest(DEFAULT_DAYS, DEFAULT_TIME, accountZone()))
                else -> null
            }
        }

    fun pressDay(day: Int) =
        edit { current ->
            val id = current?.id ?: return@edit null
            val days = toggleDay(current.daysOfWeek.orEmpty(), day)
            if (days == null) {
                local.update { it.copy(failure = KEEP_A_DAY) }
                null
            } else {
                api.update(id, ReminderRequest(daysOfWeek = days))
            }
        }

    fun setTime(
        hour: Int,
        minute: Int,
    ) {
        val chosen = LocalTime.of(hour, minute)
        if (state.value
                ?.reminder
                ?.timeOfDay
                ?.let(::parseTime) == chosen
        ) {
            return
        }
        edit { current ->
            val id = current?.id ?: return@edit null
            if (current.timeOfDay?.let(::parseTime) == chosen) return@edit null
            api.update(id, ReminderRequest(timeOfDay = String.format(Locale.ROOT, "%02d:%02d", hour, minute)))
        }
    }

    /** The account's own zone, because that is the one the server schedules in; the phone's is a fallback. */
    private suspend fun accountZone(): String =
        try {
            api.accountTimeZone()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } ?: deviceZone()

    /** One change at a time, online only; a refusal shows the server's sentence and then the server's truth. */
    private fun edit(work: suspend (ReminderResponse?) -> ReminderResponse?) {
        val now = local.value
        if (now.busy || !now.read || now.setupMissing || state.value?.online != true) return
        local.update { it.copy(busy = true, failure = null) }
        viewModelScope.launch {
            try {
                scheduleLock.withLock {
                    if (online.first()) save(work)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } finally {
                local.update { it.copy(busy = false) }
            }
        }
    }

    private suspend fun save(work: suspend (ReminderResponse?) -> ReminderResponse?) {
        try {
            work(prefs.reminderSchedule.first())?.let { scheduler.onScheduleRead(it) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: OfflineException) {
            // The screen already says changes need a connection.
        } catch (caught: Exception) {
            local.update { it.copy(failure = caught.failureText(), setupMissing = caught.isFeatureDisabled()) }
            read()
        }
    }

    /** [askPermission] launches Android's prompt; it is only called when the permission is missing. */
    fun setNotify(
        on: Boolean,
        askPermission: () -> Unit,
    ) {
        when {
            !on -> turnNotifyOff()
            permissionGranted() -> turnNotifyOn()
            else -> askPermission()
        }
    }

    /** A refusal leaves the phone off and directs the user to Android's notification settings. */
    fun permissionAnswered(granted: Boolean) {
        permission.value = granted
        viewModelScope.launch { prefs.setReminderPermissionDenied(!granted) }
        if (granted) turnNotifyOn() else local.update { it.copy(refused = true) }
    }

    /** Back from the app's notification settings: the answer may have changed there. */
    fun refreshPermission() {
        val granted = permissionGranted()
        permission.value = granted
        if (granted) local.update { it.copy(refused = false) }
    }

    private fun turnNotifyOn() {
        permission.value = true
        viewModelScope.launch {
            prefs.setReminderNotify(true)
            scheduler.reschedule()
            local.update { it.copy(refused = false) }
        }
    }

    private fun turnNotifyOff() {
        viewModelScope.launch {
            prefs.setReminderNotify(false)
            scheduler.reschedule()
            local.update { it.copy(testNote = "") }
        }
    }

    /** Local, so no server is asked: the server's test route sends to Web Push subscriptions, which the phone has none of. */
    fun sendTest() {
        if (!permissionGranted()) {
            permission.value = false
            local.update { it.copy(refused = true, testNote = "") }
            return
        }
        if (state.value?.deviceOn != true || state.value?.online != true) return
        postTest()
        local.update { it.copy(testNote = REMINDER_SENT) }
    }
}

internal fun parseTime(time: String): LocalTime? =
    try {
        LocalTime.parse(time)
    } catch (_: DateTimeParseException) {
        null
    }

/** The PWA's `isFeatureDisabled`: an older server answers the reminder routes like the push ones. */
private fun Exception.isFeatureDisabled() =
    this is ProblemException && problem.status == 403 && problem.code == "FEATURE_DISABLED"

private fun Exception.failureText(): String =
    when (this) {
        is ProblemException -> problem.errors.firstOrNull()?.message ?: problem.detail
        else -> message ?: SAVE_FAILED
    }
