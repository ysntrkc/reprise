package com.reprise.app

import android.app.Activity
import android.app.Application
import android.net.ConnectivityManager
import android.os.Bundle
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import androidx.work.Configuration
import androidx.work.WorkManager
import com.reprise.app.data.api.EncryptedTokenStore
import com.reprise.app.data.api.KeystoreCipher
import com.reprise.app.data.db.RepriseDatabase
import com.reprise.app.data.sync.SyncWorkerFactory
import com.reprise.app.data.sync.online
import com.reprise.app.session.rest.Foreground
import com.reprise.app.session.rest.SessionNotifier
import com.reprise.app.session.today.AppShortcuts
import com.reprise.app.update.ApkInstaller
import com.reprise.app.update.DataStoreUpdateStore
import com.reprise.app.update.LATEST_RELEASE_URL
import com.reprise.app.update.UpdateChecker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import kotlin.time.Clock

/** Builds [container] on first use and hands WorkManager a factory that can build [SyncWorker]s. */
class RepriseApplication :
    Application(),
    Configuration.Provider {
    val container: AppContainer by lazy {
        AppContainer(
            context = this,
            db = Room.databaseBuilder(this, RepriseDatabase::class.java, "reprise.db").build(),
            tokens =
                EncryptedTokenStore(
                    PreferenceDataStoreFactory.create(produceFile = { preferencesDataStoreFile("tokens") }),
                    KeystoreCipher(),
                ),
            baseUrl = BuildConfig.API_BASE_URL,
            cacheDir = cacheDir,
            workManager = WorkManager.getInstance(this),
            online = getSystemService(ConnectivityManager::class.java).online(),
            // A debug build is signed with the debug key, so a release APK could never install over it.
            updates = if (BuildConfig.DEBUG) null else updates(),
        ).also { container ->
            scope.launch { container.watchStatsCache() }
        }
    }

    /** The ongoing notification and the rest alarm; receivers reach it without an activity. */
    val notifier by lazy { SessionNotifier(this, container.reads, container.prefs, container.clock) }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var watching = false

    /** Called by the activity: from then on every rest change moves the alarm and the notification. */
    fun watchSession() {
        if (watching) return
        watching = true
        scope.launch { notifier.watch() }
        scope.launch { AppShortcuts(this@RepriseApplication, container.reads).watch() }
    }

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(
            object : ActivityLifecycleCallbacks {
                override fun onActivityStarted(activity: Activity) {
                    val cameToFront = !Foreground.visible
                    Foreground.started()
                    if (cameToFront) scope.launch { container.backgroundLimits.appForegrounded(container.clock()) }
                }

                override fun onActivityStopped(activity: Activity) {
                    Foreground.stopped()
                    if (!Foreground.visible) {
                        scope.launch {
                            container.backgroundLimits.appBackgrounded(
                                container.clock(),
                            )
                        }
                    }
                }

                override fun onActivityCreated(
                    activity: Activity,
                    savedInstanceState: Bundle?,
                ) = Unit

                override fun onActivityResumed(activity: Activity) = Unit

                override fun onActivityPaused(activity: Activity) = Unit

                override fun onActivitySaveInstanceState(
                    activity: Activity,
                    outState: Bundle,
                ) = Unit

                override fun onActivityDestroyed(activity: Activity) = Unit
            },
        )
    }

    private fun updates(): Updates {
        val checker =
            UpdateChecker(
                latestUrl = LATEST_RELEASE_URL,
                currentVersion = BuildConfig.VERSION_NAME,
                store =
                    DataStoreUpdateStore(
                        PreferenceDataStoreFactory.create(produceFile = { preferencesDataStoreFile("update") }),
                    ),
                now = { Clock.System.now() },
            )
        return Updates(checker::check, checker::download, ApkInstaller(this), File(cacheDir, "updates"))
    }

    override val workManagerConfiguration: Configuration
        get() =
            Configuration
                .Builder()
                .setWorkerFactory(
                    SyncWorkerFactory(
                        { container.engine },
                    ) { container.backgroundLimits.periodicSyncRan(container.clock()) },
                ).build()
}
