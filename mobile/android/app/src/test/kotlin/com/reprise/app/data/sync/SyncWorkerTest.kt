package com.reprise.app.data.sync

import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.reprise.app.data.db.MetaEntity
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class SyncWorkerTest {
    private val rig = SyncRig()
    private val context = RuntimeEnvironment.getApplication()
    private var periodicRuns = 0
    private val factory = SyncWorkerFactory({ rig.engine }) { periodicRuns += 1 }
    private lateinit var workManager: WorkManager
    private lateinit var scheduler: SyncScheduler

    @Before
    fun setUp() {
        val config =
            Configuration
                .Builder()
                .setWorkerFactory(factory)
                .setExecutor(SynchronousExecutor())
                .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
        workManager = WorkManager.getInstance(context)
        scheduler = SyncScheduler(workManager)
    }

    @After
    fun tearDown() {
        WorkManagerTestInitHelper.closeWorkDatabase()
        rig.close()
    }

    private fun worker(full: Boolean = false) =
        TestListenableWorkerBuilder<SyncWorker>(context)
            .setWorkerFactory(factory)
            .setInputData(SyncScheduler.input(full))
            .build()

    private fun periodicWorker() = TestListenableWorkerBuilder<SyncWorker>(context).setWorkerFactory(factory).build()

    @Test
    fun should_noteThePeriodicRun_when_thePeriodicWorkRuns() {
        // Given: the periodic request carries no input; "Sync now" and sign-in always do
        rig.failPull(503)

        // When
        runBlocking { periodicWorker().doWork() }

        // Then: noted even though the run failed: the system let it start
        assertEquals(1, periodicRuns)
    }

    @Test
    fun should_notNoteAPeriodicRun_when_theRunWasAskedFor() {
        // Given
        rig.page()

        // When
        runBlocking { worker().doWork() }
        runBlocking { worker(full = true).doWork() }

        // Then
        assertEquals(0, periodicRuns)
    }

    @Test
    fun should_succeed_when_theRunCompletes() {
        // Given
        rig.page()

        // When
        val result = runBlocking { worker().doWork() }

        // Then
        assertEquals(ListenableWorker.Result.success(), result)
        assertEquals(1, rig.pullRequests().size)
    }

    @Test
    fun should_recordTheFailureAndRetry_when_theServerIsUnavailable() {
        // Given
        rig.failPull(503)

        // When
        val result = runBlocking { worker().doWork() }

        // Then: a transient fault retries with WorkManager's backoff, and the user can see it
        assertEquals(ListenableWorker.Result.retry(), result)
        assertNotNull(runBlocking { rig.db.meta().get(SYNC_META_KEY) }!!.lastSyncError)
    }

    @Test
    fun should_stopRetryingAndSaySo_when_theAppIsTooOld() {
        // Given: only an update helps, so retrying would only drain the battery
        rig.page(changes = listOf(buildJsonObject { put("entityType", "BODY_SCAN") }))

        // When
        val result = runBlocking { worker().doWork() }

        // Then
        assertEquals(ListenableWorker.Result.failure(), result)
        assertTrue(runBlocking { rig.db.meta().get(SYNC_META_KEY) }!!.lastSyncError!!.contains("too old"))
    }

    @Test
    fun should_walkFromTheStart_when_askedForAFullRun() {
        // Given
        runBlocking { rig.db.meta().put(MetaEntity(key = SYNC_META_KEY, cursor = "C0")) }
        rig.page()

        // When
        runBlocking { worker(full = true).doWork() }

        // Then
        assertEquals(
            "true",
            rig
                .pullRequests()
                .single()
                .requestUrl!!
                .queryParameter("full"),
        )
    }

    @Test
    fun should_keepOnePeriodicSyncEvery15MinutesOnAnyNetwork_when_scheduledTwice() {
        // Given / When
        scheduler.schedulePeriodic()
        scheduler.schedulePeriodic()

        // Then
        val infos = workManager.getWorkInfosForUniqueWork(SyncScheduler.PERIODIC).get()
        val info = infos.single()
        assertEquals(TimeUnit.MINUTES.toMillis(15), info.periodicityInfo!!.repeatIntervalMillis)
        assertEquals(NetworkType.CONNECTED, info.constraints.requiredNetworkType)
    }

    @Test
    fun should_tellTheEngine_when_syncNowIsAsked() {
        // Given: a tap while a worker runs is dropped by KEEP, so the engine must hear it directly
        var requested = 0
        val scheduler = SyncScheduler(workManager) { requested += 1 }

        // When
        scheduler.syncNow()

        // Then
        assertEquals(1, requested)
    }

    @Test
    fun should_runOnceTheNetworkIsBack_when_syncNowIsAskedOffline() {
        // Given: "Sync now" while offline waits for the network rather than failing
        rig.page()
        val id = scheduler.syncNow().id
        assertEquals(WorkInfo.State.ENQUEUED, workManager.getWorkInfoById(id).get()!!.state)

        // When
        WorkManagerTestInitHelper.getTestDriver(context)!!.setAllConstraintsMet(id)

        // Then: a CoroutineWorker finishes off the test executor, so wait for its final state
        val deadline = System.currentTimeMillis() + 10_000
        while (!workManager
                .getWorkInfoById(id)
                .get()!!
                .state.isFinished &&
            System.currentTimeMillis() < deadline
        ) {
            Thread.sleep(50)
        }
        assertEquals(WorkInfo.State.SUCCEEDED, workManager.getWorkInfoById(id).get()!!.state)
        assertEquals(1, rig.pullRequests().size)
    }
}
