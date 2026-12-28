package com.reprise.app

import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.reprise.app.account.ChangePasswordScreen
import com.reprise.app.auth.AuthNavHost
import com.reprise.app.auth.AuthViewModel
import com.reprise.app.conflict.ConflictSheet
import com.reprise.app.conflict.ConflictViewModel
import com.reprise.app.conflict.DeadLetterNotice
import com.reprise.app.exercise.ExerciseDetailScreen
import com.reprise.app.exercise.ExerciseDetailViewModel
import com.reprise.app.exercise.ExerciseEditorScreen
import com.reprise.app.exercise.ExerciseEditorViewModel
import com.reprise.app.exercise.ExercisesScreen
import com.reprise.app.exercise.ExercisesViewModel
import com.reprise.app.measurement.MeasurementsScreen
import com.reprise.app.measurement.MeasurementsViewModel
import com.reprise.app.place.PlacesScreen
import com.reprise.app.place.PlacesViewModel
import com.reprise.app.place.RackScreen
import com.reprise.app.place.RackViewModel
import com.reprise.app.recovery.RecoveryScreen
import com.reprise.app.recovery.RecoveryViewModel
import com.reprise.app.reminder.ReminderScreen
import com.reprise.app.reminder.ReminderViewModel
import com.reprise.app.reminder.openBackgroundLimitsSettings
import com.reprise.app.reminder.postReminderNotification
import com.reprise.app.routine.RoutineEditorScreen
import com.reprise.app.routine.RoutineEditorViewModel
import com.reprise.app.routine.RoutineFromSessionViewModel
import com.reprise.app.session.history.HistoryScreen
import com.reprise.app.session.history.HistoryViewModel
import com.reprise.app.session.rest.NotificationAsk
import com.reprise.app.session.rest.mayNotify
import com.reprise.app.session.screen.SessionScreen
import com.reprise.app.session.screen.SessionViewModel
import com.reprise.app.session.today.TodayScreen
import com.reprise.app.session.today.TodayViewModel
import com.reprise.app.settings.MoreRow
import com.reprise.app.settings.SettingsScreen
import com.reprise.app.settings.SettingsViewModel
import com.reprise.app.share.IncomingShareViewModel
import com.reprise.app.share.ShareDestination
import com.reprise.app.share.ShareReception
import com.reprise.app.share.ShareSheet
import com.reprise.app.stats.BalanceScreen
import com.reprise.app.stats.BalanceState
import com.reprise.app.stats.StatsExerciseScreen
import com.reprise.app.stats.StatsExerciseViewModel
import com.reprise.app.stats.StatsScreen
import com.reprise.app.stats.StatsViewModel
import com.reprise.app.symptom.DiaryScreen
import com.reprise.app.symptom.DiaryViewModel
import com.reprise.app.symptom.SymptomEditorScreen
import com.reprise.app.symptom.SymptomEditorViewModel
import com.reprise.app.tools.ASSISTANTS
import com.reprise.app.tools.ASSISTANTS_ROUTE
import com.reprise.app.tools.AccountDeletionViewModel
import com.reprise.app.tools.INVITES
import com.reprise.app.tools.PendingDeletionBanner
import com.reprise.app.tools.SETTINGS_DATA
import com.reprise.app.tools.SETTINGS_EXPORT
import com.reprise.app.tools.TOKENS
import com.reprise.app.tools.accountToolDestinations
import com.reprise.app.tools.dataToolDestinations
import com.reprise.app.update.UpdateDialog
import com.reprise.app.update.UpdateViewModel
import com.reprise.core.recovery.StrengthAfterBreak
import com.reprise.core.units.WeightUnit
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import java.time.ZoneId

private const val CHANGE_PASSWORD = "change-password"
private const val SESSION = "session"
private const val FROM = "from"
private const val PLACES = "places"
private const val REMINDERS = "settings/reminders"
private const val ROUTINE_EDITOR = "routine"
private const val SESSION_DAY = "sessionDay"
private const val SESSION_UPDATED = "sessionUpdated"
private const val EXERCISE_STATS = "stats/{exerciseId}"
private const val BALANCE = "stats/balance"
private const val RECOVERY = "stats/recovery"
private const val MEASUREMENTS = "stats/measurements"
private const val DIARY = "stats/symptoms"
private const val SYMPTOM_ADD = "$DIARY/new"
private const val SYMPTOM_EDIT = "$DIARY/{symptomId}/edit"
private val settingsTools = setOf(TOKENS, ASSISTANTS_ROUTE, INVITES, SETTINGS_EXPORT, SETTINGS_DATA)
private val statsDetails = setOf(EXERCISE_STATS, BALANCE, RECOVERY, MEASUREMENTS, DIARY)

internal fun exerciseStatsRoute(exerciseId: String) = "stats/${Uri.encode(exerciseId)}"

internal fun routineEditorRoute(
    id: String? = null,
    sessionDay: String? = null,
    updated: Boolean = false,
): String {
    val route = "$ROUTINE_EDITOR/${id?.let(Uri::encode) ?: "new"}"
    return if (sessionDay == null) route else "$route?$SESSION_DAY=${Uri.encode(sessionDay)}&$SESSION_UPDATED=$updated"
}

const val PASSWORD_CHANGED = "Password changed. Other devices will need to sign in again."

/**
 * Signed out or signed in, decided by whether a refresh token is stored. A session the server ends
 * (a refused refresh) returns to sign in with the data kept, so the same user signing in again
 * keeps their queued sets; only "Sign out" deletes.
 */
@Composable
fun RepriseRoot(
    container: AppContainer,
    versionName: String,
) {
    var signedIn by remember { mutableStateOf<Boolean?>(null) }
    val auth = viewModel { AuthViewModel(container.auth) }
    val shares =
        viewModel { IncomingShareViewModel(container.shareApi, container.online, container.engine::pullAfterWrite) }
    val update =
        container.updates?.let {
            viewModel {
                UpdateViewModel(
                    it.check,
                    it.download,
                    it.installer,
                    it.directory,
                )
            }
        }
    LaunchedEffect(Unit) {
        val stored = container.tokens.read() != null
        if (stored) container.startSync()
        signedIn = stored
    }
    LaunchedEffect(Unit) {
        container.api.signedOut.collect {
            container.scheduler.cancelAll()
            signedIn = false
            (shares.destination as? ShareDestination.Link)?.let {
                container.shareToOpen.compareAndSet(null, it.token)
            }
            shares.reset()
        }
    }
    when (signedIn) {
        null -> {
            Surface(Modifier.fillMaxSize()) {}
        }

        false -> {
            AuthNavHost(auth, onSignedIn = { signedIn = true })
        }

        true -> {
            SignedIn(container, auth, versionName, update, shares) {
                shares.reset()
                signedIn = false
            }
        }
    }
    update?.let { UpdateDialog(it) }
}

/** The navigation bar's destinations, in the PWA's order. */
internal enum class Tab(
    val route: String,
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
) {
    TRAIN("train", "Train", Icons.Outlined.FitnessCenter, Icons.Rounded.FitnessCenter),
    HISTORY("history", "History", Icons.Outlined.History, Icons.Rounded.History),
    EXERCISES("exercises", "Exercises", Icons.AutoMirrored.Outlined.MenuBook, Icons.AutoMirrored.Rounded.MenuBook),
    STATS("stats", "Stats", Icons.Outlined.Insights, Icons.Rounded.Insights),
    SETTINGS("settings", "Settings", Icons.Outlined.Settings, Icons.Rounded.Settings),
}

@Composable
private fun SignedIn(
    container: AppContainer,
    auth: AuthViewModel,
    versionName: String,
    update: UpdateViewModel?,
    shares: IncomingShareViewModel,
    onSignedOut: () -> Unit,
) {
    val settings =
        viewModel {
            SettingsViewModel(
                db = container.db,
                prefs = container.prefs,
                online = container.online,
                syncing = container.engine.running,
                requestSync = { container.scheduler.syncNow() },
                runSync = { container.engine.run() },
                signOut = container.auth::signOut,
                changeUnit = container.units::change,
                isAdmin = container.units.isAdmin,
                loadMore = container.moreReads::read,
            )
        }
    val today =
        viewModel {
            TodayViewModel(
                reads = container.reads,
                unit = container.prefs.unit,
                waiting = container.db.outbox().observeCount(),
                online = container.online,
                create = container.sessionWrites::create,
                clock = container.clock,
                listIncoming = container.shareApi::listIncoming,
            )
        }
    val history =
        viewModel { HistoryViewModel(reads = container.reads, unit = container.prefs.unit, clock = container.clock) }
    LaunchedEffect(Unit) {
        // A run queued offline already waits for the network; this covers the gap with none queued.
        container.online
            .drop(1)
            .filter { it }
            .collect { container.scheduler.syncNow() }
    }
    val nav = rememberNavController()
    val deletion = viewModel { AccountDeletionViewModel(container.accountApi, container.units) }
    val deletionBanner: @Composable () -> Unit = { PendingDeletionBanner(deletion) }
    val pendingShare by container.shareToOpen.collectAsStateWithLifecycle()
    LaunchedEffect(pendingShare, shares.busy) {
        val token = pendingShare ?: return@LaunchedEffect
        if (!shares.busy && container.shareToOpen.compareAndSet(token, null)) shares.openLink(token)
    }
    LaunchedEffect(Unit) {
        container.sessionToOpen.filterNotNull().collect {
            container.sessionToOpen.value = null
            nav.navigate("$SESSION/$it")
        }
    }
    LaunchedEffect(Unit) {
        container.startEmpty.filter { it }.collect {
            container.startEmpty.value = false
            nav.openTab(Tab.TRAIN)
            today.openEmpty()
        }
    }
    LaunchedEffect(Unit) {
        container.openToday.filter { it }.collect {
            container.openToday.value = false
            nav.popBackStack(Tab.TRAIN.route, inclusive = false)
        }
    }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var showingColumnMap by remember { mutableStateOf(false) }
    val route =
        nav
            .currentBackStackEntryAsState()
            .value
            ?.destination
            ?.route
    val tab =
        when {
            route == SETTINGS_EXPORT && showingColumnMap -> {
                null
            }

            route == REMINDERS || route in settingsTools -> {
                Tab.SETTINGS
            }

            route in statsDetails -> {
                // openTab keeps Train at the bottom and at most one tab root above it.
                Tab.entries.firstOrNull { it != Tab.TRAIN && runCatching { nav.getBackStackEntry(it.route) }.isSuccess }
                    ?: Tab.TRAIN
            }

            else -> {
                Tab.entries.firstOrNull { it.route == route }
            }
        }
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            tab?.let {
                NavBar(it) { next ->
                    val returningToRoot = next == tab && (route in statsDetails || route == REMINDERS)
                    if (!returningToRoot || !nav.popBackStack(next.route, inclusive = false)) nav.openTab(next)
                }
            }
        },
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            // Over every signed-in screen while a refused change is on record.
            DeadLetterNotice(container.db.deadLetters())
            ScreenNavHost(
                nav,
                startDestination = Tab.TRAIN.route,
                modifier = Modifier.fillMaxWidth().weight(1f),
            ) {
                screen(Tab.TRAIN.route) {
                    val model = viewModel { RecoveryViewModel(container.recoveryRepository) }
                    val recovery by model.state.collectAsStateWithLifecycle()
                    val backgroundHint by container.backgroundLimits.showHint.collectAsStateWithLifecycle(false)
                    val appContext = LocalContext.current
                    TodayScreen(
                        today,
                        onOpenSession = { nav.navigate("$SESSION/$it") },
                        onNewRoutine = { nav.navigate(routineEditorRoute()) },
                        onEditRoutine = { nav.navigate(routineEditorRoute(it)) },
                        onPasteLink = shares::openPaste,
                        onIncomingShare = shares::openIncoming,
                        recovery = recovery,
                        onOpenRecovery = {
                            nav.openTab(Tab.STATS)
                            nav.navigate(RECOVERY) { popUpTo(Tab.STATS.route) }
                        },
                        showBackgroundHint = backgroundHint,
                        onOpenBackgroundSettings = { openBackgroundLimitsSettings(appContext) },
                        onDismissBackgroundHint = { scope.launch { container.backgroundLimits.dismiss() } },
                        belowTopBar = deletionBanner,
                    )
                }
                routineEditorDestination(container, nav) { warning ->
                    scope.launch { snackbar.showSnackbar(warning) }
                }
                screen(
                    "$SESSION/{id}?$FROM={$FROM}",
                    arguments = listOf(navArgument(FROM) { nullable = true }),
                ) { entry ->
                    val id = entry.arguments?.getString("id").orEmpty()
                    val fromHistory = entry.arguments?.getString(FROM) == Tab.HISTORY.route
                    val session =
                        viewModel(key = "session-$id") {
                            SessionViewModel(
                                id,
                                container.reads,
                                container.prefs,
                                container.sessionWrites::update,
                                container.sessionWrites::complete,
                                container.sessionWrites::delete,
                                container.sessionWrites::reopen,
                                container.clock,
                            )
                        }
                    val routineActions =
                        viewModel {
                            RoutineFromSessionViewModel(
                                container.routineWrites,
                                container.routineDrafts,
                                container.clock,
                            )
                        }
                    SessionScreen(
                        session,
                        onBack = { nav.popBackStack() },
                        onDeleted = {
                            nav.popBackStack()
                            nav.openTab(Tab.HISTORY)
                        },
                        backLabel = if (fromHistory) "Back to History" else "Back to Train",
                        loadExercisePicture = container.pictures::load,
                        routineActions = routineActions,
                        symptomReads = container.symptomReads,
                        newSymptomEditor = { prefill ->
                            SymptomEditorViewModel(
                                null,
                                container.symptomReads,
                                container.symptomWrites,
                                container.clock,
                                prefill = prefill,
                            )
                        },
                        onOpenRoutine = { routineId, day, updated ->
                            nav.navigate(routineEditorRoute(routineId, day, updated))
                        },
                    )
                    NotificationAsk(container.prefs)
                }
                screen(Tab.HISTORY.route) {
                    HistoryScreen(
                        history,
                        onOpen = { nav.navigate("$SESSION/$it?$FROM=${Tab.HISTORY.route}") },
                        belowTopBar = deletionBanner,
                    )
                }
                exerciseDestinations(container, nav, deletionBanner)
                statsDestinations(container, nav, deletionBanner)
                screen(Tab.SETTINGS.route) {
                    SettingsScreen(
                        viewModel = settings,
                        versionName = versionName,
                        versionSuffix = update?.versionSuffix,
                        onVersionTap = update?.let { it::reopen },
                        onChangePassword = {
                            auth.openChangePassword()
                            nav.navigate(CHANGE_PASSWORD)
                        },
                        onSignedOut = onSignedOut,
                        belowTopBar = deletionBanner,
                        onOpen = { row ->
                            when (row) {
                                MoreRow.PLACES -> nav.navigate(PLACES)
                                MoreRow.REMINDERS -> nav.navigate(REMINDERS)
                                MoreRow.TOKENS -> nav.navigate(TOKENS)
                                MoreRow.ASSISTANTS -> nav.navigate(ASSISTANTS)
                                MoreRow.INVITES -> if (container.units.isAdmin.value) nav.navigate(INVITES)
                                MoreRow.EXPORT -> nav.navigate(SETTINGS_EXPORT)
                                MoreRow.DATA -> nav.navigate(SETTINGS_DATA)
                            }
                        },
                    )
                }
                accountToolDestinations(container, nav, Tab.SETTINGS.route)
                dataToolDestinations(container, nav, deletion, deletionBanner) { showingColumnMap = it }
                screen(REMINDERS) { ReminderDestination(container, nav) }
                screen(PLACES) {
                    val places =
                        viewModel {
                            PlacesViewModel(
                                reads = container.reads,
                                unit = container.prefs.unit,
                                create = container.placeWrites::create,
                                archive = container.placeWrites::archive,
                                bringBack = container.placeWrites::bringBack,
                                clock = container.clock,
                            )
                        }
                    PlacesScreen(places, onEdit = { nav.navigate("$PLACES/$it") }, onBack = { nav.popBackStack() })
                }
                screen("$PLACES/{id}") { entry ->
                    val id = entry.arguments?.getString("id").orEmpty()
                    val rack =
                        viewModel(key = "rack-$id") {
                            RackViewModel(id, container.reads, container.placeWrites::describe, container.clock)
                        }
                    RackScreen(rack, onSaved = { nav.popBackStack() }, onBack = { nav.popBackStack() })
                }
                screen(CHANGE_PASSWORD) {
                    ChangePasswordScreen(
                        viewModel = auth,
                        onChanged = {
                            nav.popBackStack(Tab.SETTINGS.route, inclusive = false)
                            scope.launch { snackbar.showSnackbar(PASSWORD_CHANGED) }
                        },
                        onBack = { nav.popBackStack(Tab.SETTINGS.route, inclusive = false) },
                    )
                }
            }
        }
    }
    // Over every signed-in screen while a conflict waits.
    val conflicts = viewModel { ConflictViewModel(container.db) }
    ConflictSheet(conflicts)
    ShareReception(
        shares,
        onAnswered = today::removeIncomingShare,
        onAdded = { nav.navigate(routineEditorRoute(it)) },
        goToTrain = { nav.openTab(Tab.TRAIN) },
    )
}

private fun NavGraphBuilder.routineEditorDestination(
    container: AppContainer,
    nav: NavHostController,
    showDraftWarning: (String) -> Unit,
) {
    screen(
        "$ROUTINE_EDITOR/{id}?$SESSION_DAY={$SESSION_DAY}&$SESSION_UPDATED={$SESSION_UPDATED}",
        arguments =
            listOf(
                navArgument(SESSION_DAY) { nullable = true },
                navArgument(SESSION_UPDATED) {
                    type = NavType.BoolType
                    defaultValue = false
                },
            ),
    ) { entry ->
        val id = checkNotNull(entry.arguments?.getString("id")).takeUnless { it == "new" }
        val editor =
            viewModel {
                RoutineEditorViewModel(
                    id = id,
                    reads = container.reads,
                    unit = container.prefs.unit,
                    writes = container.routineWrites,
                    drafts = container.routineDrafts,
                    clock = container.clock,
                    savedState = entry.savedStateHandle,
                    sessionDay = entry.arguments?.getString(SESSION_DAY),
                    updatedFromSession = entry.arguments?.getBoolean(SESSION_UPDATED) == true,
                )
            }
        val online by container.online.collectAsStateWithLifecycle(initialValue = false)
        val sharing = id?.let { viewModel { container.shareViewModel(it) } }
        RoutineEditorScreen(
            editor,
            onBack = {
                nav.popBackStack()
                editor.draftError?.let(showDraftWarning)
            },
            online = online,
            onShare = { sharing?.open() },
            onDuplicate = { copy ->
                nav.navigate(routineEditorRoute(copy)) {
                    popUpTo(entry.destination.id) { inclusive = true }
                }
            },
        )
        if (sharing != null && sharing.opened) {
            ShareSheet(sharing, editor.savedName.ifBlank { "routine" })
        }
    }
}

private fun NavGraphBuilder.exerciseDestinations(
    container: AppContainer,
    nav: NavHostController,
    deletionBanner: @Composable () -> Unit,
) {
    val library = Tab.EXERCISES.route
    screen(library) {
        val exercises = viewModel { ExercisesViewModel(container.reads) }
        ExercisesScreen(
            exercises,
            onOpen = { nav.navigate("$library/$it") },
            onNew = { nav.navigate("$library/new") },
            belowTopBar = deletionBanner,
        )
    }
    screen("$library/{id}") { entry ->
        val id = checkNotNull(entry.arguments?.getString("id"))
        val detail =
            viewModel {
                ExerciseDetailViewModel(id, container.reads, container.prefs.unit, container.exerciseApi::delete)
            }
        ExerciseDetailScreen(
            detail,
            container.pictures::load,
            onBack = { nav.popBackStack() },
            onEdit = { nav.navigate("$library/$id/edit") },
            onDeleted = { nav.popBackStack(library, inclusive = false) },
            onProgress = { nav.navigate(exerciseStatsRoute(id)) },
        )
    }
    screen("$library/new") { ExerciseEditor(container, null, nav) }
    screen("$library/{id}/edit") { entry ->
        ExerciseEditor(container, checkNotNull(entry.arguments?.getString("id")), nav)
    }
}

@Composable
private fun ExerciseEditor(
    container: AppContainer,
    id: String?,
    nav: NavHostController,
) {
    val editor =
        viewModel {
            ExerciseEditorViewModel(
                id,
                container.reads,
                container.online,
                create = container.exerciseApi::create,
                update = container.exerciseApi::update,
            )
        }
    ExerciseEditorScreen(editor, onBack = { nav.popBackStack() }, onSaved = { nav.popBackStack() })
}

private fun NavGraphBuilder.statsDestinations(
    container: AppContainer,
    nav: NavHostController,
    deletionBanner: @Composable () -> Unit,
) {
    screen(Tab.STATS.route) {
        val model =
            viewModel {
                StatsViewModel(
                    cache = container.statsCache,
                    online = container.online,
                    unsynced = container.db.outbox().observeCountFor("WORKOUT_SESSION"),
                    load = { container.statsApi.records() },
                )
            }
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(model, lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { model.observe() }
        }
        val state by model.state.collectAsStateWithLifecycle()
        val unsynced by model.unsynced.collectAsStateWithLifecycle(initialValue = 0)
        val unit by container.prefs.unit.collectAsStateWithLifecycle(initialValue = WeightUnit.KG)
        StatsScreen(
            state,
            unsynced,
            unit,
            onRetry = model::retry,
            onOpenExercise = { nav.navigate(exerciseStatsRoute(it)) },
            onOpenBalance = { nav.navigate(BALANCE) },
            onOpenRecovery = { nav.navigate(RECOVERY) },
            belowTopBar = deletionBanner,
            onOpenMeasurements = { nav.navigate(MEASUREMENTS) },
            onOpenDiary = { nav.navigate(DIARY) },
        )
    }
    screen(EXERCISE_STATS) { entry ->
        val id = entry.arguments?.getString("exerciseId").orEmpty()
        StatsExerciseDestination(container, id, nav)
    }
    screen(BALANCE) {
        val repository = container.balanceRepository
        val state by repository.state.collectAsStateWithLifecycle(initialValue = BalanceState.Loading)
        val scope = rememberCoroutineScope()
        BalanceScreen(
            state,
            onWindow = { window -> scope.launch { repository.setWindow(window) } },
            onBack = { nav.popBackStack() },
        )
    }
    screen(RECOVERY) {
        val model = viewModel { RecoveryViewModel(container.recoveryRepository) }
        val recovery by model.state.collectAsStateWithLifecycle()
        val unit by container.prefs.unit.collectAsStateWithLifecycle(initialValue = WeightUnit.KG)
        RecoveryScreen(recovery, onBack = { nav.popBackStack() }, unit = unit)
    }
    screen(DIARY) {
        val model = viewModel { DiaryViewModel(container.symptomReads, container.symptomWrites, container.clock) }
        DiaryScreen(
            model,
            onBack = { nav.popBackStack() },
            onAdd = { nav.navigate(SYMPTOM_ADD) },
            onEdit = { nav.navigate("$DIARY/${Uri.encode(it)}/edit") },
        )
    }
    screen(SYMPTOM_ADD) { SymptomEditorDestination(container, null, nav) }
    screen(SYMPTOM_EDIT) { entry ->
        SymptomEditorDestination(container, requireNotNull(entry.arguments?.getString("symptomId")), nav)
    }
    screen(MEASUREMENTS) {
        val model =
            viewModel { MeasurementsViewModel(container.measurementApi, container.statsCache, container.online) }
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(model, lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { model.observe() }
        }
        val unit by container.prefs.unit.collectAsStateWithLifecycle(initialValue = WeightUnit.KG)
        MeasurementsScreen(model, unit, ZoneId.systemDefault(), container.clock, onBack = { nav.popBackStack() })
    }
}

@Composable
private fun SymptomEditorDestination(
    container: AppContainer,
    id: String?,
    nav: NavHostController,
) {
    val model =
        viewModel { SymptomEditorViewModel(id, container.symptomReads, container.symptomWrites, container.clock) }
    SymptomEditorScreen(model, editing = id != null, onBack = { nav.popBackStack() })
}

@Composable
private fun StatsExerciseDestination(
    container: AppContainer,
    exerciseId: String,
    nav: NavHostController,
) {
    val model =
        viewModel {
            StatsExerciseViewModel(
                exerciseId = exerciseId,
                savedState = createSavedStateHandle(),
                cache = container.statsCache,
                online = container.online,
                unsynced = container.db.outbox().observeCountFor("WORKOUT_SESSION"),
                loadRecords = container.statsApi::records,
                loadProgression = container.statsApi::progression,
                clock = container.clock,
            )
        }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(model, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { model.observe() }
    }
    val state by model.state.collectAsStateWithLifecycle()
    val unsynced by model.unsynced.collectAsStateWithLifecycle(initialValue = 0)
    val unit by container.prefs.unit.collectAsStateWithLifecycle(initialValue = WeightUnit.KG)
    val afterBreak by remember(exerciseId) { container.recoveryRepository.strengthAfterBreak(exerciseId) }
        .collectAsStateWithLifecycle(initialValue = StrengthAfterBreak.None)
    StatsExerciseScreen(
        state,
        unsynced,
        unit,
        afterBreak,
        onBack = { nav.popBackStack() },
        onRetry = model::retry,
        onRange = model::setRange,
        onMetric = model::setMetric,
        onSelect = model::select,
        onOpenSession = { nav.navigate("$SESSION/${Uri.encode(it)}?$FROM=${Tab.HISTORY.route}") },
    )
}

/** One copy of each tab on the stack, above Train: back from another tab returns to Train. */
private fun NavHostController.openTab(tab: Tab) {
    if (currentDestination?.route in settingsTools) {
        // Discard the tool's view model before saving the tab's back stack.
        popBackStack(Tab.SETTINGS.route, inclusive = false)
        if (tab == Tab.SETTINGS) return
    }
    navigate(tab.route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
private fun ReminderDestination(
    container: AppContainer,
    nav: NavHostController,
) {
    val context = LocalContext.current.applicationContext
    val model =
        viewModel {
            ReminderViewModel(
                api = container.reminderApi,
                prefs = container.prefs,
                scheduler = container.reminderScheduler,
                online = container.online,
                permissionGranted = context::mayNotify,
                postTest = { postReminderNotification(context) },
                deviceZone = { ZoneId.systemDefault().id },
            )
        }
    ReminderScreen(model, onBack = { nav.popBackStack() })
}

@Composable
private fun NavBar(
    selected: Tab,
    onSelect: (Tab) -> Unit,
) = NavigationBar {
    Tab.entries.forEach { tab ->
        val on = tab == selected
        NavigationBarItem(
            selected = on,
            onClick = { onSelect(tab) },
            icon = { Icon(if (on) tab.selectedIcon else tab.icon, contentDescription = null) },
            label = { Text(tab.label) },
        )
    }
}
