package com.reprise.app

import android.content.Context
import androidx.work.WorkManager
import com.reprise.app.auth.AuthRepository
import com.reprise.app.data.api.ApiClient
import com.reprise.app.data.api.TokenStore
import com.reprise.app.data.api.defaultHttpClient
import com.reprise.app.data.db.OutboxRepository
import com.reprise.app.data.db.RepriseDatabase
import com.reprise.app.data.sync.SyncEngine
import com.reprise.app.data.sync.SyncScheduler
import com.reprise.app.exercise.ExerciseApi
import com.reprise.app.exercise.Pictures
import com.reprise.app.measurement.MeasurementApi
import com.reprise.app.place.PlaceWrites
import com.reprise.app.recovery.RecoveryRepository
import com.reprise.app.reminder.BackgroundLimits
import com.reprise.app.reminder.ReminderApi
import com.reprise.app.reminder.ReminderScheduler
import com.reprise.app.routine.RoutineDraftStore
import com.reprise.app.routine.RoutineWrites
import com.reprise.app.session.data.MirrorReads
import com.reprise.app.session.data.SessionWrites
import com.reprise.app.settings.MoreReads
import com.reprise.app.settings.Preferences
import com.reprise.app.settings.Units
import com.reprise.app.share.ShareApi
import com.reprise.app.share.ShareViewModel
import com.reprise.app.stats.BalanceRepository
import com.reprise.app.stats.StatsApi
import com.reprise.app.stats.StatsCache
import com.reprise.app.symptom.SymptomReads
import com.reprise.app.symptom.SymptomWrites
import com.reprise.app.tools.AccountApi
import com.reprise.app.tools.ExportApi
import com.reprise.app.tools.GrantApi
import com.reprise.app.tools.InviteApi
import com.reprise.app.tools.TokenApi
import com.reprise.app.update.Installer
import com.reprise.app.update.Release
import com.reprise.app.update.UpdateStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.io.File
import kotlin.time.Clock
import kotlin.time.Instant

/** The app's single instances, built once by [RepriseApplication] and by tests over fakes. */
class AppContainer(
    context: Context,
    val db: RepriseDatabase,
    val tokens: TokenStore,
    private val baseUrl: String,
    cacheDir: File,
    workManager: WorkManager,
    /** Whether the default network reaches the internet. */
    val online: Flow<Boolean>,
    val clock: () -> Instant = { Clock.System.now() },
    /** The update check; tests that do not exercise it leave it out. */
    val updates: Updates? = null,
    http: OkHttpClient = defaultHttpClient(),
) {
    internal val serverOrigin =
        baseUrl
            .toHttpUrl()
            .newBuilder()
            .username("")
            .password("")
            .encodedPath("/")
            .query(null)
            .fragment(null)
            .build()
            .toString()
            .removeSuffix("/")
    val statsCache = StatsCache(clock)
    val api = ApiClient(baseUrl, tokens, http, onSessionExpired = ::clearHeldAnswers)
    val statsApi = StatsApi(api, online)
    val measurementApi = MeasurementApi(api, online, statsCache)
    val pictures = Pictures(baseUrl, cacheDir, http)
    val shareApi = ShareApi(api, online)
    val prefs = Preferences(db.prefs())
    val units = Units(api, prefs, online)
    val exportApi = ExportApi(api, online)
    val accountApi = AccountApi(api, online)
    val tokenApi = TokenApi(api, online)
    val grantApi = GrantApi(api, online)
    val inviteApi = InviteApi(api, online)
    val moreReads = MoreReads(tokenApi, grantApi, inviteApi, clock)
    val reminderApi = ReminderApi(api, online)
    val backgroundLimits = BackgroundLimits(prefs, signedIn = { tokens.read() != null })
    val reminderScheduler = ReminderScheduler(context.applicationContext, prefs, backgroundLimits, clock)
    val reads = MirrorReads(db.mirror())
    val balanceRepository = BalanceRepository(reads, prefs, db.meta(), clock)
    internal val recoveryRepository = RecoveryRepository(reads, clock)

    /** A session a notification (or, from C11, a shortcut) asked to open; the root takes it. */
    val sessionToOpen = MutableStateFlow<String?>(null)

    /** A link opened before sign-in waits here, without a saved-state or storage key. */
    internal val shareToOpen = MutableStateFlow<String?>(null)

    /** The Empty session shortcut was used: Train opens the empty session's sheet. */
    val startEmpty = MutableStateFlow(false)

    internal val openToday = MutableStateFlow(false)

    private val outbox = OutboxRepository(db)
    val engine = SyncEngine(db, api, outbox, afterPull = ::refreshAfterPull, clock = clock)
    val scheduler = SyncScheduler(workManager, engine::requestRun)
    val exerciseApi = ExerciseApi(api, online, pullAfterWrite = engine::pullAfterWrite)
    val routineDrafts = RoutineDraftStore(db.prefs())
    val routineWrites = RoutineWrites(db, outbox, syncNow = { scheduler.syncNow() })
    val sessionWrites = SessionWrites(db, outbox, syncNow = { scheduler.syncNow() })
    val placeWrites = PlaceWrites(db, outbox, syncNow = { scheduler.syncNow() })
    val symptomReads = SymptomReads(reads, db)
    val symptomWrites = SymptomWrites(db, outbox, syncNow = { scheduler.syncNow() })
    val auth =
        AuthRepository(
            db,
            api,
            tokens,
            onSignedIn = ::startSync,
            stopSync = scheduler::cancelAll,
            whileSyncIdle = engine::whileIdle,
            clearHeldAnswers = {
                clearHeldAnswers()
                reminderScheduler.cancel()
            },
        )

    private suspend fun refreshAfterPull() {
        try {
            units.refresh()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The reminder read can still succeed when the profile read fails.
        }
        reminderScheduler.onScheduleRead(reminderApi.list().firstOrNull())
    }

    private fun clearHeldAnswers() {
        statsCache.dropAll()
        units.clearDeletionSchedule()
    }

    internal suspend fun watchStatsCache() =
        statsCache.watchSessionOutbox(db.outbox().observeCountFor("WORKOUT_SESSION"))

    internal fun shareViewModel(id: String) = ShareViewModel(id, shareApi, baseUrl, online, outbox)

    /** On start and after sign-in: once now, then every 15 minutes. */
    fun startSync() {
        scheduler.schedulePeriodic()
        scheduler.syncNow()
    }
}

/** What the update dialog needs, built by [RepriseApplication]. */
class Updates(
    val check: suspend (byHand: Boolean) -> UpdateStatus,
    val download: suspend (Release, File) -> File,
    val installer: Installer,
    val directory: File,
)
