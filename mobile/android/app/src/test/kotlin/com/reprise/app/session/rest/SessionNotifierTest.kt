package com.reprise.app.session.rest

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.db.inMemoryDb
import com.reprise.app.session.data.MirrorReads
import com.reprise.app.session.screen.exercise
import com.reprise.app.session.screen.session
import com.reprise.app.session.screen.set
import com.reprise.app.session.screen.uuid
import com.reprise.app.settings.Preferences
import com.reprise.core.session.RestTimer
import com.reprise.core.session.Session
import com.reprise.core.session.SessionStatus
import com.reprise.core.session.encodeSession
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import kotlin.time.Instant

/** Spec §5.2–5.3: the ongoing notification, the rest alarm and "Rest over", over a real mirror. */
@RunWith(RobolectricTestRunner::class)
class SessionNotifierTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = inMemoryDb()
    private val prefs = Preferences(db.prefs())
    private var now = Instant.parse("2026-11-14T15:38:12Z")
    private val notifier = SessionNotifier(context, MirrorReads(db.mirror()), prefs, { now })
    private val notifications = shadowOf(context.getSystemService(NotificationManager::class.java))
    private val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
    private val id = uuid(500)
    private val nowMs get() = now.toEpochMilliseconds()

    @After
    fun tearDown() = db.close()

    private val bench =
        exercise(
            1,
            0,
            listOf(set(10, 0, weightKg = 82.5, reps = 5, completed = true), set(11, 1, weightKg = 82.5, reps = 5)),
            customName = "Bench press",
        )

    private fun seed(
        draft: Session = session(bench),
        rowId: String = id,
    ) = runBlocking {
        val data = JsonObject(encodeSession(draft) + ("version" to JsonPrimitive(1)))
        db.mirror().upsert(
            listOf(MirrorEntity("WORKOUT_SESSION", rowId, "2026-11-14T15:00:00Z", null, data.toString())),
        )
    }

    private fun ongoing(): Notification? =
        notifications.allNotifications.firstOrNull { it.channelId == SESSION_CHANNEL }

    private fun title(n: Notification?) = n?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()

    private fun refresh() = runBlocking { notifier.refresh() }

    @Test
    fun should_showTheClockAndTheNextSet_when_noRestRuns() {
        // Given
        seed()

        // When
        refresh()

        // Then: the workout clock counts up from the start, no actions
        val n = ongoing()!!
        assertEquals("Next: Bench press · set 2 · 82.5 kg × 5", title(n))
        assertEquals("Workout", n.extras.getCharSequence(Notification.EXTRA_SUB_TEXT).toString())
        assertEquals(Instant.parse("2026-11-14T15:00:00Z").toEpochMilliseconds(), n.`when`)
        assertEquals(true, n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertEquals(0, n.actions?.size ?: 0)
        assertEquals(Notification.FLAG_ONGOING_EVENT, n.flags and Notification.FLAG_ONGOING_EVENT)
        assertNull(alarms.peekNextScheduledAlarm())
    }

    @Test
    fun should_countDownAndSetTheAlarm_when_aRestRuns() {
        // Given
        seed()
        runBlocking { prefs.setRestTimer(RestTimer(id, nowMs + 107_000, null, 120_000)) }

        // When
        refresh()

        // Then
        val n = ongoing()!!
        assertEquals("Rest", title(n))
        assertEquals(
            "Next: Bench press · set 2 · 82.5 kg × 5",
            n.extras.getCharSequence(Notification.EXTRA_TEXT).toString(),
        )
        assertEquals(nowMs + 107_000, n.`when`)
        assertEquals(true, n.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
        assertEquals(listOf("+30 s", "Skip"), n.actions.map { it.title.toString() })
        assertEquals(nowMs + 107_000, alarms.peekNextScheduledAlarm()!!.triggerAtTime)
    }

    @Test
    fun should_moveTheAlarm_when_thirtySecondsAreAdded() {
        // Given
        seed()
        runBlocking { prefs.setRestTimer(RestTimer(id, nowMs + 107_000, null, 120_000)) }
        refresh()

        // When
        runBlocking { notifier.act(ACTION_ADD_30) }

        // Then
        assertEquals(nowMs + 137_000, runBlocking { prefs.restTimer.first() }!!.endsAt)
        assertEquals(nowMs + 137_000, alarms.peekNextScheduledAlarm()!!.triggerAtTime)
        assertEquals(1, alarms.scheduledAlarms.size)
    }

    @Test
    fun should_cancelTheAlarm_when_theRestIsSkipped() {
        // Given
        seed()
        runBlocking { prefs.setRestTimer(RestTimer(id, nowMs + 107_000, null, 120_000)) }
        refresh()

        // When
        runBlocking { notifier.act(ACTION_STOP) }

        // Then
        assertNull(runBlocking { prefs.restTimer.first() })
        assertNull(alarms.peekNextScheduledAlarm())
        assertEquals("Next: Bench press · set 2 · 82.5 kg × 5", title(ongoing()))
    }

    @Test
    fun should_setNoAlarm_when_theAlertIsOff() {
        // Given
        seed()
        runBlocking {
            prefs.setRestAlert(false)
            prefs.setRestTimer(RestTimer(id, nowMs + 60_000, null, 60_000))
        }

        // When
        refresh()

        // Then: the countdown still shows
        assertEquals("Rest", title(ongoing()))
        assertNull(alarms.peekNextScheduledAlarm())
    }

    @Test
    fun should_holdThePausedTime_when_theRestIsPaused() {
        // Given
        seed()
        runBlocking { prefs.setRestTimer(RestTimer(id, null, 107_000, 120_000)) }

        // When
        refresh()

        // Then
        val n = ongoing()!!
        assertEquals("Paused · 1:47 left", title(n))
        assertEquals(false, n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertNull(alarms.peekNextScheduledAlarm())
    }

    @Test
    fun should_sayRestOver_when_theAlarmFiresWithTheAppAway() {
        // Given
        seed()
        runBlocking { prefs.setRestTimer(RestTimer(id, nowMs + 60_000, null, 60_000)) }
        refresh()

        // When: the end instant passes
        now = Instant.fromEpochMilliseconds(nowMs + 60_000)
        runBlocking { notifier.restOver(id, "Bench press, set 2 · 82.5 kg × 5", visible = false) }

        // Then: frame 13, and the ongoing one says the rest is over
        val over = notifications.allNotifications.first { it.channelId == REST_CHANNEL }
        assertEquals("Rest over", title(over))
        assertEquals(
            "Bench press, set 2 · 82.5 kg × 5",
            over.extras.getCharSequence(Notification.EXTRA_TEXT).toString(),
        )
        assertEquals("Rest is over", title(ongoing()))
        assertEquals(listOf("+30 s", "Done"), ongoing()!!.actions.map { it.title.toString() })
    }

    private fun restOverShown() =
        runBlocking {
            runBlocking { prefs.setRestTimer(RestTimer(id, nowMs, null, 60_000)) }
            notifier.restOver(id, "Bench press, set 2", visible = false)
            assertEquals(1, notifications.allNotifications.count { it.channelId == REST_CHANNEL })
        }

    @Test
    fun should_clearRestOver_when_theRestIsDone() {
        // Given
        seed()
        restOverShown()

        // When: Done, or Start set in the app
        runBlocking { notifier.act(ACTION_STOP) }

        // Then
        assertEquals(0, notifications.allNotifications.count { it.channelId == REST_CHANNEL })
    }

    @Test
    fun should_clearRestOver_when_theSessionIsCompleted() {
        // Given
        seed()
        restOverShown()

        // When
        seed(session(bench, status = SessionStatus.COMPLETED))
        refresh()

        // Then
        assertEquals(0, notifications.allNotifications.count { it.channelId == REST_CHANNEL })
    }

    @Test
    fun should_staySilent_when_theAlarmFiresOverAnOpenScreen() {
        // Given
        seed()
        runBlocking { prefs.setRestTimer(RestTimer(id, nowMs, null, 60_000)) }

        // When
        runBlocking { notifier.restOver(id, "Bench press, set 2", visible = true) }

        // Then
        assertEquals(0, notifications.allNotifications.count { it.channelId == REST_CHANNEL })
    }

    @Test
    fun should_goAway_when_theSessionIsCompleted() {
        // Given
        seed()
        runBlocking { prefs.setRestTimer(RestTimer(id, nowMs + 60_000, null, 60_000)) }
        refresh()

        // When
        seed(session(bench, status = SessionStatus.COMPLETED))
        runBlocking { prefs.setRestTimer(null) }
        refresh()

        // Then
        assertNull(ongoing())
        assertNull(alarms.peekNextScheduledAlarm())
    }

    @Test
    fun should_ignoreARest_when_itBelongsToAnotherSession() {
        // Given
        seed()
        runBlocking { prefs.setRestTimer(RestTimer(uuid(999), nowMs + 60_000, null, 60_000)) }

        // When
        refresh()

        // Then
        assertEquals("Next: Bench press · set 2 · 82.5 kg × 5", title(ongoing()))
        assertNull(alarms.peekNextScheduledAlarm())
    }

    @Test
    fun should_followTheNewestDraft_when_twoAreOpen() {
        // Given: an older draft and a newer one
        seed(session(bench, startedAt = "2026-11-13T09:00:00Z"), uuid(501))
        seed(session(bench.copy(customName = "Squat")))

        // When
        refresh()

        // Then
        assertEquals("Next: Squat · set 2 · 82.5 kg × 5", title(ongoing()))
    }
}
