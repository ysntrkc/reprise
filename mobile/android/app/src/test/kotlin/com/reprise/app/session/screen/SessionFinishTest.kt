package com.reprise.app.session.screen

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.reprise.app.auth.await
import com.reprise.app.auth.awaitText
import com.reprise.core.session.LoggingKind
import com.reprise.core.session.RecordBest
import com.reprise.core.session.RecordType
import com.reprise.core.session.Session
import com.reprise.core.session.SessionStatus
import com.reprise.core.units.WeightUnit
import com.reprise.core.units.formatTonnage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant
import java.time.ZoneId

/** Frames 18–19: records at log time, finishing, and the completed session. Over the real view model. */
@RunWith(RobolectricTestRunner::class)
class SessionFinishTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var rig: SessionRig
    private var deleted = 0

    @After
    fun tearDown() = rig.close()

    private val benchId = uuid(601)
    private val rowingId = uuid(602)
    private val push = uuid(800)

    /** Push A on Wednesday: the bests today's sets are judged against. */
    private val earlier =
        session(
            exercise(80, 0, listOf(set(800, 0, weightKg = 80.0, reps = 5, completed = true)), exerciseId = benchId),
            exercise(
                81,
                1,
                listOf(set(810, 0, durationSeconds = 600, distanceKm = 2.1, completed = true)),
                exerciseId = rowingId,
                kind = LoggingKind.CARDIO,
            ),
            status = SessionStatus.COMPLETED,
            startedAt = "2026-11-11T15:00:00Z",
            routineId = push,
        ).copy(performedOn = "2026-11-11", completedAt = "2026-11-11T16:00:00Z")

    private fun bench(vararg sets: com.reprise.core.session.ExerciseSet) =
        exercise(1, 0, sets.toList(), exerciseId = benchId)

    private fun rowing(completed: Boolean = false) =
        exercise(
            2,
            1,
            listOf(set(20, 0, durationSeconds = 600, distanceKm = 2.4, completed = completed)),
            exerciseId = rowingId,
            kind = LoggingKind.CARDIO,
        )

    private val loggedBench = bench(*Array(4) { set(10 + it, it, weightKg = 82.5, reps = 5, completed = true) })

    private fun completed(completedAt: String = "2026-11-14T15:10:00Z") =
        session(loggedBench, rowing(completed = true), startedAt = "2026-11-14T14:05:00Z", routineId = push)
            .copy(status = SessionStatus.COMPLETED, completedAt = completedAt)

    private fun open(
        draft: Session,
        withEarlier: Boolean = true,
        screen: Boolean = false,
    ) {
        rig = SessionRig(draft)
        rig.catalogue(benchId, """{"name":"Bench press","equipment":"barbell"}""")
        rig.catalogue(rowingId, """{"name":"Rowing machine","equipment":"machine"}""")
        rig.routine(push, """{"name":"Push A","exercises":[]}""")
        if (withEarlier) rig.seed(uuid(510), earlier)
        if (screen) compose.setContent { SessionScreen(rig.viewModel, onBack = {}, onDeleted = { deleted++ }) }
        compose.await {
            rig.viewModel.model.value?.let { m ->
                m.title == "Push A" && m.catalogue.size == 2 && (!withEarlier || m.usage.sessions.isNotEmpty())
            } == true
        }
    }

    private fun model() = rig.viewModel.model.value!!

    private fun awaitModel(check: (SessionModel) -> Boolean) =
        compose.await {
            rig.viewModel.model.value
                ?.let(check) ==
                true
        }

    @Test
    fun should_announceTheRecord_when_aLoggedSetBeatsEveryEarlierSession() {
        // Given: the bench press already logged, a record; the row still open
        open(session(loggedBench, rowing(), routineId = push))
        assertEquals(RecordType.EST_1RM, model().records[uuid(10)]?.type)

        // When
        rig.viewModel.log(uuid(20))

        // Then
        compose.await { rig.viewModel.record != null }
        assertEquals(
            RecordNote(uuid(20), "Rowing machine", RecordBest(RecordType.MAX_DISTANCE, 2.4, 2.1)),
            rig.viewModel.record,
        )
        awaitModel { it.records[uuid(20)]?.type == RecordType.MAX_DISTANCE }
    }

    @Test
    fun should_announceNothing_when_theExerciseWasNeverDoneBefore() {
        // Given
        open(session(loggedBench, rowing(), routineId = push), withEarlier = false)

        // When
        rig.viewModel.log(uuid(20))

        // Then: the first session sets no records
        awaitModel { it.exercises[1].sets[0].completed }
        assertNull(rig.viewModel.record)
        assertTrue(model().records.isEmpty())
    }

    @Test
    fun should_dropTheRecord_when_anotherWriteIsMadeOrItIsDropped() {
        // Given
        open(
            session(
                bench(set(10, 0, weightKg = 85.0, reps = 5), set(11, 1, weightKg = 85.0, reps = 5)),
                routineId = push,
            ),
        )
        rig.viewModel.log(uuid(10))
        compose.await { rig.viewModel.record != null }

        // When
        rig.viewModel.changeSet(uuid(1), uuid(11)) { it.copy(weightKg = 90.0) }

        // Then
        compose.await { rig.viewModel.record == null }

        // When: heavier than the set logged just before it, so a record again
        rig.viewModel.log(uuid(11))
        compose.await { rig.viewModel.record?.setId == uuid(11) }
        rig.viewModel.dropRecord()

        // Then
        assertNull(rig.viewModel.record)
    }

    @Test
    fun should_announceNothing_when_aSetOnlyMatchesOneLoggedBeforeItToday() {
        // Given: the first 85 kg set already logged, a record over Wednesday's 80 kg
        open(
            session(
                bench(set(10, 0, weightKg = 85.0, reps = 5, completed = true), set(11, 1, weightKg = 85.0, reps = 5)),
                routineId = push,
            ),
        )

        // When
        rig.viewModel.log(uuid(11))

        // Then: today's own set is part of what it must beat
        awaitModel { it.exercises[0].sets[1].completed }
        assertNull(rig.viewModel.record)
        assertEquals(setOf(uuid(10)), model().records.keys)
    }

    @Test
    fun should_notOfferComplete_when_anExerciseHasNoSets() {
        // Given: an exercise added with no sets yet
        open(
            session(
                bench(set(10, 0, weightKg = 82.5, reps = 5)),
                exercise(3, 1, emptyList(), customName = "Dips"),
                routineId = push,
            ),
        )

        // When
        rig.viewModel.log(uuid(10))
        awaitModel { it.exercises[0].sets[0].completed }
        rig.viewModel.showList()

        // Then
        awaitModel { it.primary is Primary.Back }
    }

    @Test
    fun should_reopenAfterTheCompletion_when_tappedWhileItIsStillWriting() {
        // Given
        open(session(loggedBench, rowing(completed = true), routineId = push))

        // When: Reopen queued straight behind Complete
        rig.viewModel.complete()
        rig.viewModel.reopen()

        // Then: the reopen read the completed row, not the draft before it
        compose.await { rig.stored().reopenedAt != null }
        assertEquals(SessionStatus.DRAFT, rig.stored().status)
        assertNull(rig.viewModel.error)
    }

    @Test
    fun should_offerCompleteWithTheRestRunning_when_everySetIsLogged() {
        // Given
        open(session(bench(set(10, 0, weightKg = 82.5, reps = 5)), rowing(completed = true), routineId = push))

        // When
        rig.viewModel.log(uuid(10))

        // Then: frame 18
        awaitModel { it.primary == Primary.Complete }
        assertEquals(SessionView.LIST, rig.viewModel.view)
        compose.await { rig.restTimer() != null }

        // When: back in Focus, the footer moves on instead
        rig.viewModel.focus(uuid(1))

        // Then
        awaitModel { it.primary is Primary.Next }

        // When
        rig.viewModel.showList()
        awaitModel { it.primary == Primary.Complete }
        rig.viewModel.primary()

        // Then
        compose.await { rig.stored().status == SessionStatus.COMPLETED }
    }

    @Test
    fun should_summariseAndOfferReopen_when_completedWithinTwoDays() {
        // Given / When
        open(completed())

        // Then
        val summary = model().summary!!
        assertEquals("2026-11-11", summary.previousPerformedOn)
        assertEquals(listOf(benchId, rowingId), summary.records.map { it.exerciseId })
        assertEquals(2, summary.versusLast?.size)
        assertEquals("2026-11-14T15:10:00Z", model().completedAt)
        assertTrue(model().canReopen)
    }

    @Test
    fun should_offerNoReopen_when_completedMoreThanTwoDaysAgo() {
        // Given / When: 48 h 38 min ago
        open(completed("2026-11-12T15:00:00Z"))

        // Then
        assertFalse(model().canReopen)
    }

    @Test
    fun should_offerNoSummary_when_theSessionIsOpen() {
        // Given / When
        open(session(loggedBench, rowing(), routineId = push))

        // Then
        assertNull(model().summary)
        assertFalse(model().canReopen)
    }

    @Test
    fun should_offerNoReopen_when_aDraftStillCarriesACompletionStamp() {
        // Given / When: a draft as a pull may leave it
        open(session(loggedBench, rowing(), routineId = push).copy(completedAt = "2026-11-14T15:10:00Z"))

        // Then: only a completed session is reopened
        assertFalse(model().canReopen)
    }

    @Test
    fun should_reopenIntoFocus_when_reopenIsTapped() {
        // Given
        open(completed())
        rig.viewModel.showList()

        // When
        rig.viewModel.reopen()

        // Then
        compose.await { rig.stored().status == SessionStatus.DRAFT }
        assertEquals(rig.now.toString(), rig.stored().reopenedAt)
        awaitModel { !it.readOnly }
        assertEquals(SessionView.FOCUS, rig.viewModel.view)
    }

    @Test
    fun should_sayWhy_when_reopeningIsRefused() {
        // Given
        open(completed())
        rig.writeFails = IllegalStateException("A session can only be reopened within 48 hours of completing it")

        // When
        rig.viewModel.reopen()

        // Then
        compose.await { rig.viewModel.error == "A session can only be reopened within 48 hours of completing it" }
        assertEquals(SessionStatus.COMPLETED, rig.stored().status)

        // When: no message
        rig.writeFails = IllegalStateException()
        rig.viewModel.reopen()

        // Then
        compose.await { rig.viewModel.error == "Could not reopen" }
    }

    @Test
    fun should_buildOnTheStoredRow_when_editedAfterCompletingAndReopening() {
        // Given
        open(session(loggedBench, rowing(completed = true), routineId = push))
        rig.viewModel.complete()
        awaitModel { it.readOnly }

        // When
        rig.viewModel.reopen()
        awaitModel { !it.readOnly }
        rig.viewModel.changeSet(uuid(1), uuid(10)) { it.copy(reps = 6) }

        // Then: the edit keeps the reopen stamp, which only the stored row has
        compose.await {
            rig
                .stored()
                .exercises[0]
                .sets[0]
                .reps == 6
        }
        assertEquals(rig.now.toString(), rig.stored().reopenedAt)
        assertEquals(SessionStatus.DRAFT, rig.stored().status)
    }

    @Test
    fun should_drawFrame18_when_aRecordIsLoggedAndEverySetIsDone() {
        // Given
        open(session(loggedBench, rowing(), routineId = push), screen = true)
        rig.viewModel.focus(uuid(2))

        // When
        compose.onNodeWithText("Log set 1").performClick()

        // Then
        compose.awaitText("New record · Rowing machine, distance 2.4 km")
        compose.onNodeWithContentDescription("New record. Rowing machine, distance 2.4 km, up from 2.1.").assertExists()
        compose.onNodeWithText("Every set is logged. Complete the session when ready.").assertExists()
        assertEquals(2, compose.onAllNodesWithText("Record").fetchSemanticsNodes().size)
        compose.onNodeWithText("Skip").assertExists()
        // The footer's, and the list's own
        assertEquals(2, compose.onAllNodesWithText("Complete session").fetchSemanticsNodes().size)

        // When: five seconds on
        compose.mainClock.advanceTimeBy(5_000)

        // Then
        compose.await { rig.viewModel.record == null }
        compose.onNodeWithText("New record · Rowing machine, distance 2.4 km").assertDoesNotExist()
    }

    @Test
    fun should_completeFromTheFooter_when_everySetIsLogged() {
        // Given
        open(session(loggedBench, rowing(), routineId = push), screen = true)
        rig.viewModel.log(uuid(20))
        awaitModel { it.primary == Primary.Complete }

        // When: the footer's button is the last drawn
        compose.onAllNodesWithText("Complete session")[1].performClick()

        // Then
        compose.await { rig.stored().status == SessionStatus.COMPLETED }
    }

    @Test
    fun should_markTheRecordSet_when_itIsLoggedInFocus() {
        // Given: two bench sets open, heavier than Wednesday's
        open(
            session(
                bench(set(10, 0, weightKg = 85.0, reps = 5), set(11, 1, weightKg = 85.0, reps = 5)),
                routineId = push,
            ),
            screen = true,
        )

        // When
        compose.onNodeWithText("Log set 1").performClick()

        // Then: still on the bench press, the logged set marked
        compose.await { rig.viewModel.record != null }
        compose.onNodeWithContentDescription("Logged, record").assertExists()
        compose.onNodeWithText("Record · e1RM 99 kg").assertExists()
    }

    @Test
    fun should_drawFrame19_when_theSessionIsCompleted() {
        // Given / When
        open(completed(), screen = true)

        // Then
        compose.awaitText(completedLine("2026-11-14T15:10:00Z", rig.now.toJavaInstant(), ZoneId.systemDefault()))
        compose.onNodeWithText("Reopen").assertExists()
        compose.onNodeWithText("Time").assertExists()
        compose.onNodeWithText("1 h 05").assertExists()
        compose.onNodeWithText("Working sets").assertExists()
        compose.onNodeWithText("5").assertExists()
        compose.onNodeWithText(formatTonnage(1650.0, WeightUnit.KG)).assertExists()
        compose.onNodeWithText("Bench press · e1RM 96 kg · also top weight, volume").assertExists()
        compose.onNodeWithText("Rowing machine · distance 2.4 km").assertExists()
        compose.onNodeWithText("vs last Push A, 11 Nov").assertExists()
        compose.onNodeWithText("+2.5 kg").assertExists()
        compose.onNodeWithText("Same").assertExists()
        compose.onNodeWithText("4 × 82.5 kg × 5").assertExists()
        compose.onNodeWithText("10:00 2.4 km").assertExists()
        compose.onNodeWithText("Read-only. Reopen is offered for 48 hours after completing.").performScrollTo()
        compose.onNodeWithText("Edit").assertDoesNotExist()
        compose.onNodeWithText("Add exercise").assertDoesNotExist()

        // When
        compose.onNodeWithText("Delete session").performScrollTo().performClick()
        compose.onNodeWithText("Confirm delete").performClick()

        // Then
        compose.await { deleted == 1 }
        assertNull(rig.storedOrNull())
    }

    @Test
    fun should_saySo_when_thereIsNothingToCompareOrReopen() {
        // Given / When: the first Push A, three days ago
        open(completed("2026-11-11T10:00:00Z"), withEarlier = false, screen = true)

        // Then
        compose.awaitText("No new records this time.")
        compose.onNodeWithText("vs last Push A").assertExists()
        compose.onNodeWithText("Your first Push A. Next time you’ll see how it compares.").assertExists()
        compose.onNodeWithText("New today").assertDoesNotExist()
        compose.onNodeWithText("Reopen").assertDoesNotExist()
    }

    @Test
    fun should_leaveOutTheComparison_when_noExerciseHasACatalogueEntry() {
        // Given: Push A done before, today only a custom exercise
        val custom = exercise(3, 0, listOf(set(30, 0, reps = 10, completed = true)), customName = "Sled push")
        open(
            session(custom, startedAt = "2026-11-14T14:05:00Z", routineId = push)
                .copy(status = SessionStatus.COMPLETED, completedAt = "2026-11-14T15:10:00Z"),
            screen = true,
        )

        // Then
        compose.awaitText("10 reps")
        compose.onNodeWithText("vs last Push A, 11 Nov").assertDoesNotExist()
        compose.onNodeWithText("vs last Push A").assertDoesNotExist()
    }

    @Test
    fun should_reopenIntoFocus_when_reopenIsTappedOnTheSummary() {
        // Given
        open(completed(), screen = true)
        compose.awaitText("Reopen")

        // When
        compose.onNodeWithText("Reopen").performClick()

        // Then
        compose.await { rig.stored().status == SessionStatus.DRAFT }
        compose.await {
            rig.viewModel.view == SessionView.FOCUS && rig.viewModel.model.value
                ?.readOnly == false
        }
        compose.onNodeWithText("Reopen").assertDoesNotExist()
    }
}

private fun kotlin.time.Instant.toJavaInstant(): Instant = Instant.ofEpochMilli(toEpochMilliseconds())
