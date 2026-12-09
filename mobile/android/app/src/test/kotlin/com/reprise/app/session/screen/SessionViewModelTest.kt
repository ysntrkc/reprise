package com.reprise.app.session.screen

import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.reprise.app.auth.await
import com.reprise.core.session.HoldTimer
import com.reprise.core.session.LoggingKind
import com.reprise.core.session.RestDefaults
import com.reprise.core.session.RestTimer
import com.reprise.core.session.SessionStatus
import com.reprise.core.session.SetType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.Instant

/** The session's state and its logging path: the PWA's `SessionPage`, without the screen. */
@RunWith(RobolectricTestRunner::class)
class SessionViewModelTest {
    // The await helper waits through a compose rule's idling; nothing is drawn.
    @get:Rule val compose = createComposeRule()
    private lateinit var rig: SessionRig

    @After
    fun tearDown() = rig.close()

    private val nowMs get() = rig.now.toEpochMilliseconds()

    private fun open(vararg exercises: com.reprise.core.session.SessionExercise): SessionModel {
        rig = SessionRig(session(*exercises))
        compose.await { rig.viewModel.model.value != null }
        return rig.viewModel.model.value!!
    }

    private fun model() = rig.viewModel.model.value!!

    private fun awaitModel(check: (SessionModel) -> Boolean) =
        compose.await {
            rig.viewModel.model.value
                ?.let(check) ==
                true
        }

    private val bench =
        exercise(1, 0, List(3) { set(10 + it, it, weightKg = 80.0, reps = 5, completed = it == 0) }, targetSets = 3)
    private val row = exercise(2, 1, List(2) { set(20 + it, it, weightKg = 60.0, reps = 8) })

    @Test
    fun should_offerAnUpdateOnlyForTheNamedLiveRoutine_when_theSessionIsCompleted() {
        // Given: a completed session, whose routine has not been mirrored yet.
        val id = uuid(601)
        val completed = session(bench, status = SessionStatus.COMPLETED, routineId = id)
        rig = SessionRig(completed)
        awaitModel { it.readOnly }
        assertNull(model().routineForUpdate)

        // When / Then: an archived routine still exists, and stays eligible.
        rig.routine(id, """{"name":"Pull A","archived":true,"version":7}""")
        awaitModel { it.routineForUpdate?.version == 7 }
        assertEquals(id, model().routineForUpdate?.id)

        // When / Then: a numeric name cannot qualify, and neither can a tombstone.
        rig.routine(id, """{"name":123,"version":8}""")
        awaitModel { it.title == "123" }
        assertNull(model().routineForUpdate)
        runBlocking {
            val row = checkNotNull(rig.db.mirror().get("ROUTINE", id))
            rig.db.mirror().upsert(listOf(row.copy(deletedAt = row.updatedAt, data = """{"name":"Pull A"}""")))
        }
        awaitModel { it.title == "Workout" }
        assertNull(model().routineForUpdate)

        // When / Then: a reopened session cannot update a live routine.
        rig.routine(id, """{"name":"Pull A"}""")
        rig.seed(rig.id, completed.copy(status = SessionStatus.DRAFT))
        awaitModel { !it.readOnly && it.title == "Pull A" }
        assertNull(model().routineForUpdate)
    }

    @Test
    fun should_focusTheFirstExerciseWithASetLeft_when_opened() {
        // Given / When
        val done = exercise(3, 0, listOf(set(30, weightKg = 50.0, reps = 5, completed = true)))
        val model = open(done, row.copy(orderIndex = 1))

        // Then
        assertEquals(SessionView.FOCUS, rig.viewModel.view)
        assertEquals(row.id, model.focus!!.exercise.id)
        assertEquals(1, model.currentIndex)
        assertEquals(listOf(true, false), model.done)
        assertEquals(Primary.LogSet("Log set 1", row.sets[0].id), model.primary)
    }

    @Test
    fun should_logTheLiveSetAndRestBetweenSets_when_logIsTapped() {
        // Given
        open(bench, row)

        // When
        rig.viewModel.primary()

        // Then: written, still on the same exercise, rest at the default between sets
        compose.await {
            rig
                .stored()
                .exercises[0]
                .sets[1]
                .completed
        }
        awaitModel { it.primary == Primary.LogSet("Log set 3", bench.sets[2].id) }
        assertEquals(bench.id, model().focus!!.exercise.id)
        compose.await { rig.restTimer() != null }
        assertEquals(RestTimer(rig.id, nowMs + 120_000, null, 120_000), rig.restTimer())
    }

    @Test
    fun should_restBetweenExercises_when_theLastSetOfAnExerciseIsLogged() {
        // Given: one set left on the first exercise
        val last = bench.copy(sets = bench.sets.mapIndexed { i, s -> s.copy(completed = i < 2) })
        open(last, row)

        // When
        rig.viewModel.primary()

        // Then
        awaitModel { it.focus?.exercise?.id == row.id }
        compose.await { rig.restTimer() != null }
        assertEquals(180_000L, rig.restTimer()!!.totalMs)
    }

    @Test
    fun should_goToTheNextMemberWithoutRest_when_aSupersetSetIsLogged() {
        // Given
        val group = uuid(99)
        val a =
            exercise(
                1,
                0,
                List(2) {
                    set(10 + it, it, weightKg = 17.5, reps = 12)
                },
                supersetGroup = group,
                customName = "Cable fly",
            )
        val b =
            exercise(
                2,
                1,
                List(2) { set(20 + it, it, weightKg = 30.0, reps = 10) },
                supersetGroup = group,
                customName = "Pushdown",
            )
        val model = open(a, b)

        // Then: the frame's label names who follows
        assertEquals(Primary.LogSet("Log set 1 · then Pushdown", a.sets[0].id), model.primary)
        assertEquals("Superset · 1 of 2 · rest after Pushdown", model.focus!!.superset)

        // When
        rig.viewModel.primary()

        // Then
        awaitModel { it.focus?.exercise?.id == b.id }
        assertNull(rig.restTimer())
    }

    @Test
    fun should_openTheListWithTheStatusLine_when_everySetIsLogged() {
        // Given
        val lastOne = exercise(1, 0, listOf(set(10, weightKg = 80.0, reps = 5)))
        open(lastOne)

        // When
        rig.viewModel.primary()

        // Then: rest still runs after the last set
        compose.await { rig.viewModel.view == SessionView.LIST }
        assertEquals("Every set is logged. Complete the session when ready.", rig.viewModel.note)
        compose.await { rig.restTimer() != null }
        assertEquals(120_000L, rig.restTimer()!!.totalMs)
        // Frame 18: the footer offers Complete, the rest bar still above it
        awaitModel { it.primary == Primary.Complete }
    }

    @Test
    fun should_notRest_when_restIsOff() {
        // Given
        open(bench, row)
        runBlocking { rig.prefs.setRestDefaults(RestDefaults(null, null)) }
        compose.await { rig.viewModel.defaults == RestDefaults(null, null) }

        // When
        rig.viewModel.primary()

        // Then
        compose.await {
            rig
                .stored()
                .exercises[0]
                .sets[1]
                .completed
        }
        compose.waitForIdle()
        assertNull(rig.restTimer())
    }

    @Test
    fun should_restAMinute_when_aWarmUpIsLogged() {
        // Given
        val warm =
            exercise(
                1,
                0,
                listOf(
                    set(10, weightKg = 40.0, reps = 5, setType = SetType.WARMUP),
                    set(11, 1, weightKg = 80.0, reps = 5),
                ),
            )
        open(warm)

        // When
        rig.viewModel.primary()

        // Then
        compose.await { rig.restTimer() != null }
        assertEquals(60_000L, rig.restTimer()!!.totalMs)
    }

    @Test
    fun should_logOnce_when_logIsTappedTwiceBeforeTheWriteLands() {
        // Given
        open(bench, row)
        rig.writeGate = CompletableDeferred()

        // When
        rig.viewModel.primary()
        compose.await { rig.updates == 1 }
        rig.viewModel.log(bench.sets[1].id)
        rig.writeGate!!.complete(Unit)

        // Then
        compose.await {
            rig
                .stored()
                .exercises[0]
                .sets[1]
                .completed
        }
        compose.waitForIdle()
        assertEquals(1, rig.updates)
    }

    @Test
    fun should_buildEachEditOnTheLastOne_when_editsOutrunTheirWrites() {
        // Given: the first write is held
        open(bench, row)
        rig.writeGate = CompletableDeferred()

        // When
        rig.viewModel.changeSet(bench.id, bench.sets[1].id) { it.copy(reps = 6) }
        compose.await { rig.updates == 1 }
        rig.viewModel.changeSet(bench.id, bench.sets[2].id) { it.copy(reps = 4) }
        rig.writeGate!!.complete(Unit)

        // Then: neither edit lost
        compose.await {
            rig
                .stored()
                .exercises[0]
                .sets
                .map { it.reps } == listOf(5, 6, 4)
        }
    }

    @Test
    fun should_sayWhyTheSaveFailed_when_aWriteIsRefused() {
        // Given
        open(bench, row)
        rig.writeFails = IllegalArgumentException("exercises[0].sets[1].weightKg must be at most 9999.99")

        // When
        rig.viewModel.primary()

        // Then: nothing rests, nothing moves
        compose.await { rig.viewModel.error != null }
        assertEquals("exercises[0].sets[1].weightKg must be at most 9999.99", rig.viewModel.error)
        assertNull(rig.restTimer())
    }

    @Test
    fun should_sayCouldNotSave_when_theFailureHasNoMessage() {
        // Given
        open(bench, row)
        rig.writeFails = IllegalStateException()

        // When
        rig.viewModel.addSet(bench.id)

        // Then
        compose.await { rig.viewModel.error == "Could not save" }
    }

    @Test
    fun should_dropARefusedEdit_when_theNextEditIsBuilt() {
        // Given: one edit refused
        open(bench, row)
        rig.writeFails = IllegalStateException("refused")
        rig.viewModel.changeSet(bench.id, bench.sets[1].id) { it.copy(reps = 4) }
        compose.await { rig.viewModel.error != null }

        // When
        rig.writeFails = null
        rig.viewModel.changeSet(bench.id, bench.sets[1].id) { it.copy(rir = 2.0) }

        // Then: the next edit starts from what was stored, not from the refused draft
        compose.await {
            rig
                .stored()
                .exercises[0]
                .sets[1]
                .rir == 2.0
        }
        assertEquals(
            5,
            rig
                .stored()
                .exercises[0]
                .sets[1]
                .reps,
        )
    }

    @Test
    fun should_buildOnAPulledCopy_when_noWriteIsInFlight() {
        // Given: an edit has landed, then a pull brings another device's change
        open(bench, row)
        rig.viewModel.changeSet(bench.id, bench.sets[1].id) { it.copy(reps = 4) }
        compose.await {
            rig
                .stored()
                .exercises[0]
                .sets[1]
                .reps == 4
        }
        val pulled = rig.stored()
        val elsewhere = pulled.exercises[0].sets.map { if (it.id == bench.sets[2].id) it.copy(weightKg = 85.0) else it }
        rig.seed(
            rig.id,
            pulled.copy(
                exercises =
                    listOf(pulled.exercises[0].copy(sets = elsewhere)) + pulled.exercises.drop(1),
            ),
            version = 5,
        )
        awaitModel { it.exercises[0].sets[2].weightKg == 85.0 }

        // When
        rig.viewModel.changeSet(bench.id, bench.sets[1].id) { it.copy(rir = 2.0) }

        // Then: the pulled change survives the edit
        compose.await {
            rig
                .stored()
                .exercises[0]
                .sets[1]
                .rir == 2.0
        }
        assertEquals(
            85.0,
            rig
                .stored()
                .exercises[0]
                .sets[2]
                .weightKg,
        )
    }

    private fun warmupsFor(
        exercise: com.reprise.core.session.SessionExercise,
        equipment: String = "barbell",
    ): Warmups? {
        rig = SessionRig(session(exercise))
        rig.exercise(uuid(601), "Lift", equipment)
        awaitModel { it.focus?.equipment == equipment }
        return model().focus!!.warmups
    }

    private fun lift(
        vararg sets: com.reprise.core.session.ExerciseSet,
        kind: LoggingKind = LoggingKind.STRENGTH,
        bodyweight: Boolean = false,
    ) = exercise(1, 0, sets.toList(), exerciseId = uuid(601), kind = kind, bodyweight = bodyweight)

    @Test
    fun should_offerWarmUps_when_nothingIsLoggedAndTheWorkIsAboveTheBar() {
        // Given / When: a barbell's rungs start at the bar
        val barbell = warmupsFor(lift(set(10, 0, weightKg = 82.5, reps = 5), set(11, 1, weightKg = 82.5, reps = 5)))

        // Then
        assertEquals(82.5, barbell!!.workingKg, 0.0)
        assertEquals(98, barbell.room)
        assertEquals(20.0, barbell.rungs.first().weightKg, 0.0)
        rig.close()

        // Given / When: a dumbbell has no bar rung
        val dumbbell = warmupsFor(lift(set(10, 0, weightKg = 30.0, reps = 8)), equipment = "dumbbell")

        // Then
        assertTrue(dumbbell!!.rungs.none { it.reps == 10 })
    }

    @Test
    fun should_offerNoWarmUps_when_theExerciseCannotTakeThem() {
        // Given / When / Then: cardio, a bodyweight set, bodyweight equipment
        assertNull(warmupsFor(lift(set(10, 0, durationSeconds = 600), kind = LoggingKind.CARDIO)))
        rig.close()
        assertNull(warmupsFor(lift(set(10, 0, weightKg = 60.0, reps = 8), bodyweight = true)))
        rig.close()
        assertNull(warmupsFor(lift(set(10, 0, weightKg = 60.0, reps = 8)), equipment = "body only"))
        rig.close()
        // Warm-ups already there, or the work at the bar itself
        val warmed =
            lift(set(9, 0, weightKg = 20.0, reps = 10, setType = SetType.WARMUP), set(10, 1, weightKg = 60.0, reps = 5))
        assertNull(warmupsFor(warmed))
        rig.close()
        assertNull(warmupsFor(lift(set(10, 0, weightKg = 20.0, reps = 5))))
        rig.close()
        assertNull(warmupsFor(lift(set(10, 0, reps = 5))))
        rig.close()
        // No room left under the server's 100-set cap for all four rungs
        assertNull(warmupsFor(lift(*Array(97) { set(100 + it, it, weightKg = 82.5, reps = 5) })))
    }

    @Test
    fun should_useNoRack_when_thePlaceIsOnlyInferred() {
        // Given: equipment recorded but not described
        val gym = uuid(700)
        rig = SessionRig(session(lift(set(10, 0, weightKg = 60.0, reps = 5)), placeId = gym))
        rig.exercise(uuid(601), "Bench press", "barbell")
        rig.place(
            gym,
            """{"name":"Gym","mode":"INFERRED","equipment":[{"kind":"BARBELL","mode":"COUNT","baseKg":15,""" +
                """"implementCount":1,"plates":[{"sizeKg":5,"count":4}]}]}""",
        )

        // When
        awaitModel { it.focus?.placeName == "Gym" }

        // Then
        assertNull(model().focus!!.rack)
    }

    @Test
    fun should_hideAWeightForThisSessionOnly_when_askedAndShowItAgain() {
        // Given
        open(bench, row)

        // When
        rig.viewModel.hideToday(77.5)
        rig.viewModel.hideToday(80.0)

        // Then
        awaitModel { it.hidden == listOf(77.5, 80.0) }

        // When
        rig.viewModel.showAgain()

        // Then
        awaitModel { it.hidden.isEmpty() }
        assertEquals(0, rig.updates)
    }

    @Test
    fun should_carryTheLastSetForward_when_aSetIsAdded() {
        // Given
        open(bench, row)

        // When
        rig.viewModel.addSet(row.id)

        // Then
        compose.await {
            rig
                .stored()
                .exercises[1]
                .sets.size == 3
        }
        val added = rig.stored().exercises[1].sets[2]
        assertEquals(2, added.setIndex)
        assertEquals(60.0, added.weightKg)
        assertEquals(8, added.reps)
    }

    @Test
    fun should_startAndStopAHold_when_theHoldButtonIsTapped() {
        // Given
        val plank =
            exercise(
                1,
                0,
                List(2) {
                    set(10 + it, it, durationSeconds = 60)
                },
                kind = LoggingKind.HOLD,
                targetSets = 2,
                targetDurationSeconds = 60,
            )
        val model = open(plank)
        assertEquals(Primary.StartHold("Start hold, set 1", plank.sets[0].id), model.primary)

        // When
        rig.viewModel.primary()

        // Then
        compose.await { rig.holdTimer() != null }
        assertEquals(HoldTimer(plank.sets[0].id, nowMs), rig.holdTimer())
        awaitModel { it.primary == Primary.StopHold(plank.sets[0].id, nowMs) }

        // When: 42 s later
        val started = nowMs
        rig.now = Instant.fromEpochMilliseconds(started + 42_400)
        rig.viewModel.primary()

        // Then: the held time is logged, the timer cleared
        compose.await {
            rig
                .stored()
                .exercises[0]
                .sets[0]
                .completed
        }
        assertEquals(
            42,
            rig
                .stored()
                .exercises[0]
                .sets[0]
                .durationSeconds,
        )
        compose.await { rig.holdTimer() == null }
    }

    @Test
    fun should_logAtLeastOneSecond_when_aHoldIsStoppedAtOnce() {
        // Given
        val plank = exercise(1, 0, listOf(set(10)), kind = LoggingKind.HOLD)
        open(plank)
        rig.viewModel.primary()
        compose.await { rig.holdTimer() != null }
        awaitModel { it.primary is Primary.StopHold }

        // When
        rig.viewModel.primary()

        // Then
        compose.await {
            rig
                .stored()
                .exercises[0]
                .sets[0]
                .completed
        }
        assertEquals(
            1,
            rig
                .stored()
                .exercises[0]
                .sets[0]
                .durationSeconds,
        )
    }

    @Test
    fun should_ignoreAHoldTimer_when_itsSetIsNotOpenHere() {
        // Given: left over from another session
        val plank = exercise(1, 0, listOf(set(10)), kind = LoggingKind.HOLD)
        rig = SessionRig(session(plank))
        runBlocking { rig.prefs.setHoldTimer(HoldTimer(uuid(777), 1)) }

        // When
        compose.await { rig.viewModel.model.value != null }

        // Then
        assertEquals(Primary.StartHold("Start hold, set 1", plank.sets[0].id), model().primary)
    }

    @Test
    fun should_offerTheNextExercise_when_theCurrentOneIsDone() {
        // Given: the second exercise still has sets
        val done = exercise(1, 0, listOf(set(10, weightKg = 50.0, reps = 5, completed = true)))
        open(done, row)

        // When
        rig.viewModel.focus(done.id)

        // Then
        awaitModel { it.primary == Primary.Next("Next: Exercise 2", row.id) }

        // When
        rig.viewModel.primary()

        // Then
        awaitModel { it.focus?.exercise?.id == row.id }
    }

    @Test
    fun should_offerAllExercises_when_theLastOneIsDoneButOthersAreNot() {
        // Given
        val last = exercise(3, 1, listOf(set(30, weightKg = 50.0, reps = 5, completed = true)))
        open(row.copy(orderIndex = 0), last)

        // When
        rig.viewModel.focus(last.id)

        // Then
        awaitModel { it.primary == Primary.Next("Show all exercises", null) }

        // When
        rig.viewModel.primary()

        // Then
        assertEquals(SessionView.LIST, rig.viewModel.view)
    }

    @Test
    fun should_moveBetweenExercises_when_askedAndStayInRange() {
        // Given
        open(bench, row)

        // When / Then
        rig.viewModel.move(1)
        awaitModel { it.currentIndex == 1 }
        rig.viewModel.move(1)
        compose.waitForIdle()
        assertEquals(1, model().currentIndex)
        rig.viewModel.move(-1)
        awaitModel { it.currentIndex == 0 }
        rig.viewModel.move(-1)
        compose.waitForIdle()
        assertEquals(0, model().currentIndex)
    }

    @Test
    fun should_offerTheWayBack_when_theListIsOpen() {
        // Given
        open(bench, row)

        // When
        rig.viewModel.showList()

        // Then
        awaitModel { it.primary == Primary.Back("Back to set 2 · Exercise 1", bench.id) }

        // When
        rig.viewModel.primary()

        // Then
        assertEquals(SessionView.FOCUS, rig.viewModel.view)
    }

    @Test
    fun should_fallBackToTheFirstOpenExercise_when_theCurrentOneDisappears() {
        // Given: on the second exercise
        open(bench, row)
        rig.viewModel.focus(row.id)
        awaitModel { it.currentIndex == 1 }

        // When: a pull removes it
        rig.seed(rig.id, session(bench), version = 4)

        // Then
        awaitModel { it.focus?.exercise?.id == bench.id }
    }

    @Test
    fun should_showTheListWithoutAnAction_when_theSessionIsCompleted() {
        // Given / When
        rig = SessionRig(session(bench, row, status = SessionStatus.COMPLETED))
        compose.await { rig.viewModel.model.value != null }

        // Then
        assertTrue(model().readOnly)
        assertNull(model().primary)
    }

    @Test
    fun should_sayNotFound_when_noSuchSessionIsHere() {
        // Given
        rig = SessionRig(session(bench), id = uuid(501))
        val other =
            SessionViewModel(
                uuid(
                    502,
                ),
                com.reprise.app.session.data
                    .MirrorReads(rig.db.mirror()),
                rig.prefs,
                { _, _, _, _ -> },
                { _, _, _, _ -> },
                { _, _ -> },
                { _, _, _ -> },
                { rig.now },
            )

        // When / Then
        compose.await { other.missing }
        assertNull(other.model.value)
    }
}
