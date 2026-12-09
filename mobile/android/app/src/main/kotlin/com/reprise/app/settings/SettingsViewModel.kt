package com.reprise.app.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reprise.app.data.db.RepriseDatabase
import com.reprise.app.data.sync.SYNC_META_KEY
import com.reprise.app.data.sync.SyncOutcome
import com.reprise.core.reminder.describeSchedule
import com.reprise.core.session.RestDefaults
import com.reprise.core.units.WeightUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** The sign-out wording is `web/src/routes/SignOutControl.tsx`'s. */
const val SIGN_OUT_FAILED = "Sign out could not complete. Nothing was deleted — try again."
const val SYNC_FAILED = "The sync did not complete."
const val SYNC_ALREADY_RUNNING = "A sync is already running. Try again in a moment."

/** `web/src/components/settings/LoggingSection.tsx`'s fallback. */
const val UNIT_CHANGE_FAILED = "Could not change units"

data class SettingsState(
    /** The outbox: what "Sync now" sends. */
    val waiting: Int,
    /** The outbox and the dead letters: everything sign-out would destroy. */
    val unsent: Int,
    val lastSynced: String,
    val syncError: String?,
    val online: Boolean,
    val syncing: Boolean,
    val initial: String?,
    /** The display name, else the email; null before the first sign-in wrote either. */
    val name: String?,
    /** Shown under [name] only when [name] is the display name. */
    val email: String?,
)

/** The device-only logging settings and the account's unit, as last stored. */
data class Logging(
    val effort: Boolean,
    val rest: RestDefaults,
    val alert: Boolean,
    val unit: WeightUnit,
)

data class Failure(
    val message: String,
    val detail: String?,
)

/**
 * Frame 22: the account, how sync stands, units and logging, all read live from Room. Sign-out
 * follows the PWA's `SignOutControl`: nothing unsent signs out at once; unsent work asks first,
 * offering a sync only while online.
 */
class SettingsViewModel(
    db: RepriseDatabase,
    private val prefs: Preferences,
    private val online: Flow<Boolean>,
    syncing: Flow<Boolean>,
    /** Enqueues the expedited run, which waits for a network. */
    private val requestSync: () -> Unit,
    /** Runs a sync here and now, for the sign-out dialog, which must know how it ended. */
    private val runSync: suspend () -> SyncOutcome?,
    private val signOut: suspend () -> Unit,
    /** [Units.change]: online only, and it stores the unit once the server took it. */
    private val changeUnit: suspend (WeightUnit) -> Unit,
    /** [Units.isAdmin]: Invites is for an administrator, and its count is read only for one. */
    private val isAdmin: Flow<Boolean> = flowOf(false),
    /** [MoreReads.read]: the counts behind the More rows, read online. */
    private val loadMore: suspend (Boolean) -> MoreCounts = { MoreCounts() },
    today: () -> LocalDate = LocalDate::now,
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
) : ViewModel() {
    /** Null until the first read: an unknown count must never be taken for zero. */
    val state: StateFlow<SettingsState?> =
        combine(
            combine(db.outbox().observeCount(), db.deadLetters().observeCount(), ::Pair),
            db.meta().observe(SYNC_META_KEY),
            online,
            syncing,
        ) { (waiting, dead), meta, isOnline, isSyncing ->
            val displayName = meta?.userDisplayName?.trim()?.takeIf { it.isNotEmpty() }
            SettingsState(
                waiting = waiting,
                unsent = waiting + dead,
                lastSynced = lastSyncedText(meta?.lastPulledAt, isOnline, today(), zone, locale),
                syncError = meta?.lastSyncError,
                online = isOnline,
                syncing = isSyncing,
                initial = initialOf(meta?.userDisplayName, meta?.userEmail),
                name = displayName ?: meta?.userEmail,
                email = meta?.userEmail.takeIf { displayName != null },
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val logging: StateFlow<Logging?> =
        combine(prefs.effort, prefs.restDefaults, prefs.restAlert, prefs.unit, ::Logging)
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val counts = MutableStateFlow(MoreCounts())

    /** Frame 11's More section: the role, the cached schedule's line and the counts read online. */
    val more: StateFlow<MoreState> =
        combine(isAdmin, prefs.reminderSchedule, counts, online) { admin, schedule, known, connected ->
            MoreState(admin, describeSchedule(listOfNotNull(schedule)), if (connected) known else MoreCounts())
        }.stateIn(viewModelScope, SharingStarted.Eagerly, MoreState(false, null, MoreCounts()))

    /** Refresh on each visit and while the role or connection changes. The screen owns the read. */
    suspend fun observeMore() {
        try {
            combine(online, isAdmin, ::Pair).collectLatest { (connected, admin) ->
                counts.value = MoreCounts()
                if (connected) counts.value = loadMore(admin)
            }
        } finally {
            counts.value = MoreCounts()
        }
    }

    var confirmingSignOut by mutableStateOf(false)
        private set
    var signOutBusy by mutableStateOf(false)
        private set
    var signOutFailure by mutableStateOf<Failure?>(null)
        private set
    var savingUnit by mutableStateOf(false)
        private set
    var unitError by mutableStateOf<String?>(null)
        private set

    init {
        // The queue draining while the dialog is open (a background sync, or its own "Sync now")
        // closes it. A count reaching zero is not a tap and must never stand in for one.
        viewModelScope.launch {
            state.collect { if (confirmingSignOut && it?.unsent == 0) confirmingSignOut = false }
        }
    }

    fun syncNow() = requestSync()

    fun setEffort(on: Boolean) {
        viewModelScope.launch { prefs.setEffort(on) }
    }

    fun setAlert(on: Boolean) {
        viewModelScope.launch { prefs.setRestAlert(on) }
    }

    /** [seconds] null is Off; the other default is read back, never taken from the screen. */
    fun setRest(
        betweenSets: Boolean,
        seconds: Int?,
    ) {
        viewModelScope.launch {
            val current = prefs.restDefaults.first()
            prefs.setRestDefaults(
                if (betweenSets) current.copy(betweenSets = seconds) else current.copy(betweenExercises = seconds),
            )
        }
    }

    /** One change at a time; the unit in force stays until the server has taken the new one. */
    fun chooseUnit(unit: WeightUnit) {
        if (savingUnit || logging.value?.unit == unit) return
        savingUnit = true
        unitError = null
        viewModelScope.launch {
            try {
                changeUnit(unit)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (caught: Exception) {
                unitError = caught.message ?: UNIT_CHANGE_FAILED
            } finally {
                savingUnit = false
            }
        }
    }

    fun requestSignOut(onSignedOut: () -> Unit) {
        val unsent = state.value?.unsent ?: return
        if (signOutBusy) return
        if (unsent == 0) {
            leave(onSignedOut)
        } else {
            signOutFailure = null
            confirmingSignOut = true
        }
    }

    fun signOutAnyway(onSignedOut: () -> Unit) {
        if (!signOutBusy) leave(onSignedOut)
    }

    /** Always available, even mid-sync: it closes the dialog and destroys nothing. */
    fun cancelSignOut() {
        confirmingSignOut = false
    }

    fun syncBeforeSigningOut() =
        guarded { failure ->
            try {
                if (runSync() == null) failure(Failure(SYNC_ALREADY_RUNNING, null))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (caught: Exception) {
                failure(Failure(SYNC_FAILED, caught.message))
            }
        }

    private fun leave(onSignedOut: () -> Unit) =
        guarded { failure ->
            try {
                signOut()
                confirmingSignOut = false
                onSignedOut()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (caught: Exception) {
                failure(Failure(SIGN_OUT_FAILED, caught.message))
            }
        }

    /** One action at a time; busy is reset however the action ends. */
    private fun guarded(action: suspend ((Failure) -> Unit) -> Unit) {
        if (signOutBusy) return
        signOutFailure = null
        signOutBusy = true
        viewModelScope.launch {
            try {
                action { signOutFailure = it }
            } finally {
                signOutBusy = false
            }
        }
    }
}
