package com.reprise.app.session.today

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.reprise.app.auth.await
import com.reprise.app.auth.awaitText
import com.reprise.core.api.model.IncomingShareResponse
import com.reprise.core.api.model.SharePerson
import com.reprise.core.recovery.Recovery
import com.reprise.core.recovery.computeRecovery
import com.reprise.core.session.SessionStatus
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.toJavaInstant

private const val P1 = "00000000-0000-7000-8000-0000000000b1"
private const val P2 = "00000000-0000-7000-8000-0000000000b2"
private const val R1 = "00000000-0000-7000-8000-0000000000a1"
private const val E1 = "00000000-0000-7000-8000-0000000000e1"
private const val E2 = "00000000-0000-7000-8000-0000000000e2"
private const val E3 = "00000000-0000-7000-8000-0000000000e3"
private const val G1 = "00000000-0000-7000-8000-0000000000f1"

private const val FOOTNOTE =
    "Weights are the first set of each exercise. Start creates the session on this phone; it syncs when online."

/** Frames 01–03: Today, the start sheet and the second-open-session guard. */
@RunWith(RobolectricTestRunner::class)
class TodayScreenTest {
    @get:Rule val compose = createComposeRule()
    private val rig = TodayRig()
    private val opened = mutableListOf<String>()
    private val edited = mutableListOf<String>()
    private val shared = mutableListOf<String>()
    private var creates = 0
    private var pastes = 0
    private var openedLimits = 0
    private var dismissedHints = 0

    @After
    fun tearDown() = rig.close()

    private fun show(
        recovery: Recovery? = null,
        backgroundHint: Boolean = false,
    ) {
        compose.setContent {
            TodayScreen(
                rig.viewModel,
                onOpenSession = { opened += it },
                onNewRoutine = { creates++ },
                onEditRoutine = { edited += it },
                onPasteLink = { pastes++ },
                onIncomingShare = { shared += it },
                recovery = recovery,
                showBackgroundHint = backgroundHint,
                onOpenBackgroundSettings = { openedLimits++ },
                onDismissBackgroundHint = { dismissedHints++ },
            )
        }
        compose.await { rig.viewModel.state.value != null }
    }

    private fun pullA() {
        rig.place(P1, "Gym")
        rig.exercise(E1, "Deadlift")
        rig.exercise(E2, "Face pull", "cable")
        rig.exercise(E3, "Hammer curl", "dumbbell")
        rig.routine(
            R1,
            "Pull A",
            placeId = P1,
            entries =
                """[
                {"exerciseId":"$E1","orderIndex":0,"kind":"STRENGTH","targetSets":3,"targetReps":"5","targetWeightKg":60},
                {"customName":"Dead hang","orderIndex":1,"kind":"HOLD","targetSets":2,"targetDurationSeconds":45},
                {"exerciseId":"$E2","orderIndex":2,"kind":"STRENGTH","targetSets":3,"targetReps":"15","supersetGroup":"$G1",
                 "targetWeightKg":20},
                {"exerciseId":"$E3","orderIndex":3,"kind":"STRENGTH","targetSets":3,"supersetGroup":"$G1"}
                ]""",
        )
    }

    private fun openDraft() {
        rig.routine("r0", "Push A", archived = true)
        rig.session(
            "open",
            "2026-11-14",
            status = "DRAFT",
            routineId = "r0",
            placeId = P1,
            startedAt = "2026-11-14T15:05:00Z",
            exercises =
                """[{"id":"x1","exerciseId":"$E1","orderIndex":0,"kind":"STRENGTH","bodyweight":false,"sets":[
                {"id":"s1","setIndex":0,"setType":"WORKING","reps":5,"weightKg":100,"perSide":false,"completed":true},
                {"id":"s2","setIndex":1,"setType":"WORKING","reps":5,"weightKg":100,"perSide":false,"completed":false}]},
                {"id":"x2","exerciseId":"$E2","orderIndex":1,"kind":"STRENGTH","bodyweight":false,"sets":[
                {"id":"s3","setIndex":0,"setType":"WORKING","reps":5,"weightKg":40,"perSide":false,"completed":false}]}]""",
        )
    }

    private fun startButton(label: String) = compose.onNodeWithText(label).performScrollTo()

    @Test
    fun should_placeRecoveryBetweenTheNextRoutineAndTheRemainingRoutines_when_historyIsRecent() {
        // Given: Zulu is the next routine despite its name, because it has never been done.
        rig.routine(R1, "Zulu")
        rig.routine("r2", "Alpha")
        rig.session("done", "2026-11-13", routineId = "r2")
        val recovery =
            computeRecovery(
                emptyList(),
                emptyMap(),
                TodayRig.NOW.toJavaInstant(),
            ).copy(hasRecentSession = true)

        // When
        show(recovery)

        // Then
        val next = compose.onNode(hasText("Next routine", ignoreCase = true) and hasText("Zulu"))
        val cardTop = compose.onNodeWithText("Recovery").getUnclippedBoundsInRoot().top
        assertTrue(next.getUnclippedBoundsInRoot().bottom < cardTop)
        val remaining = compose.onNode(hasText("Alpha") and hasText("last yesterday", substring = true))
        assertTrue(cardTop < remaining.getUnclippedBoundsInRoot().top)
        compose.onNodeWithText("Abdominals, Abductors, Adductors: not trained lately").assertExists()
        next.performClick()
        compose.awaitText("Start Zulu")
    }

    @Test
    fun should_showTheBackgroundLimitsHintBelowRecovery_when_theHintIsDue() {
        // Given
        rig.routine(R1, "Zulu")
        rig.routine("r2", "Alpha")
        rig.session("done", "2026-11-13", routineId = "r2")
        val recovery =
            computeRecovery(emptyList(), emptyMap(), TodayRig.NOW.toJavaInstant()).copy(hasRecentSession = true)

        // When
        show(recovery, backgroundHint = true)

        // Then
        val map = compose.onNodeWithText("Recovery map").getUnclippedBoundsInRoot()
        val hint = compose.onNodeWithText("Background limits are holding Reprise back").getUnclippedBoundsInRoot()
        val remaining = compose.onNode(hasText("Alpha") and hasText("last yesterday", substring = true))
        assertTrue(map.bottom < hint.top)
        assertTrue(hint.bottom < remaining.getUnclippedBoundsInRoot().top)
        compose
            .onNodeWithText(
                "Sync and reminders were late. On Xiaomi phones, turn on Autostart for Reprise and set its " +
                    "battery use to “No restrictions”.",
            ).assertExists()
    }

    @Test
    fun should_offerOpenSettingsAndNotNowAtTouchSize_when_theHintShows() {
        // Given
        rig.routine(R1, "Zulu")
        show(backgroundHint = true)

        // When
        compose
            .onNodeWithText("Open settings")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        compose
            .onNodeWithText("Not now")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        // Then
        assertEquals(1, openedLimits)
        assertEquals(1, dismissedHints)
    }

    @Test
    fun should_notShowTheBackgroundLimitsHint_when_itIsNotDue() {
        // Given
        rig.routine(R1, "Zulu")

        // When
        show()

        // Then
        compose.onNodeWithText("Background limits are holding Reprise back").assertDoesNotExist()
    }

    @Test
    fun should_showArchivedOnlyOnRequest_when_aRoutineIsArchived() {
        // Given
        rig.routine(R1, "Old routine", archived = true)
        show()

        // When
        compose.onNodeWithText("Old routine").assertDoesNotExist()
        compose.onNodeWithText("Show archived (1)").performScrollTo().performClick()

        // Then
        compose.onNodeWithText("Old routine").assertExists()
        compose.onNodeWithText("Hide archived (1)").performScrollTo().performClick()
        compose.onNodeWithText("Old routine").assertDoesNotExist()
    }

    @Test
    fun should_showCreationAndLinkActions_when_trainShows() {
        // Given / When
        show()

        // Then
        compose.onNodeWithText("New routine").performClick()
        compose.onNodeWithContentDescription("Paste a link").performClick()
        assertEquals(1, creates)
        assertEquals(1, pastes)
        compose.onNodeWithText("Shared with you", ignoreCase = true).assertDoesNotExist()
    }

    @Test
    fun should_offerEdit_when_aRoutineSheetIsOpen() {
        // Given
        pullA()
        show()

        // When
        compose.onNodeWithText("Pull A").performClick()
        compose.awaitText("Start Pull A")

        // Then
        compose.onNodeWithText("Edit").performClick()
        assertEquals(listOf(R1), edited)
        compose.onNodeWithText("Start Pull A").assertDoesNotExist()
    }

    @Test
    fun should_fetchAndShowIncomingSharesOnlyOnline_when_trainIsVisible() {
        // Given
        rig.online.value = false
        rig.incoming = listOf(IncomingShareResponse("share-1", "Upper / lower A", SharePerson("Alex"), 5))
        show()
        assertEquals(0, rig.incomingCalls)

        // When
        rig.online.value = true
        compose.awaitText("Upper / lower A")
        compose.onNodeWithText("Upper / lower A").performClick()

        // Then
        compose.onNodeWithText("Shared with you", ignoreCase = true).assertExists()
        compose.onNodeWithText("From Alex · 5 exercises").assertExists()
        assertEquals(listOf("share-1"), shared)
        assertEquals(1, rig.incomingCalls)

        // When / Then
        rig.online.value = false
        compose.await { compose.onAllNodes(hasText("Upper / lower A")).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Shared with you", ignoreCase = true).assertDoesNotExist()
    }

    @Test
    fun should_keepTheOtherSharesVisible_when_refreshAfterDeclineFails() {
        // Given
        rig.incoming =
            (1..3).map { IncomingShareResponse("share-$it", "Routine $it", SharePerson("Alex"), 5) }
        show()
        compose.awaitText("Routine 3")

        // When
        rig.incomingFails = IllegalStateException("Inbox unavailable")
        compose.runOnIdle { rig.viewModel.removeIncomingShare("share-1") }
        compose.await { rig.incomingCalls == 2 }

        // Then
        compose.onNodeWithText("Routine 1").assertDoesNotExist()
        compose.onNodeWithText("Routine 2").assertExists()
        compose.onNodeWithText("Routine 3").assertExists()
    }

    @Test
    fun should_showTheOpenSessionAndResumeIt_when_oneIsInProgress() {
        // Given
        rig.place(P1, "Gym")
        openDraft()
        show()

        // Then: frame 01's card
        compose.awaitText("IN PROGRESS · STARTED 15:05")
        compose.onNodeWithText("Push A").assertExists()
        compose.onNodeWithText("Gym · 1 of 2 exercises · 1 set logged").assertExists()

        // When
        compose.onNodeWithText("Resume").performClick()

        // Then
        assertEquals(listOf("open"), opened)
    }

    @Test
    fun should_listRoutinesLongestAgoFirst_when_someWereNeverDone() {
        // Given: the PWA's order, never done first, then the oldest
        rig.place(P1, "Gym")
        rig.routine("a", "Pull A", placeId = P1, entries = """[{"exerciseId":"$E1"},{"exerciseId":"$E2"}]""")
        rig.routine("b", "Legs", placeId = P1, entries = """[{"exerciseId":"$E1"}]""")
        rig.routine("c", "Home full body")
        rig.routine("d", "Old routine", archived = true)
        rig.session("s1", "2026-11-11", routineId = "a")
        rig.session("s2", "2026-11-08", routineId = "b")

        // When
        show()

        // Then
        compose.awaitText("Home full body")
        val names =
            compose
                .onAllNodes(hasText("Home full body") or hasText("Legs") or hasText("Pull A"), useUnmergedTree = true)
                .fetchSemanticsNodes()
                .map { it.config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString() }
        // The last completed session (Pull A) follows the list
        assertEquals(listOf("Home full body", "Legs", "Pull A"), names.take(3))
        compose.onNodeWithText("0 exercises · No place · never done").assertExists()
        compose.onNodeWithText("1 exercise · Gym · last 6 days ago").assertExists()
        compose.onNodeWithText("2 exercises · Gym · last 3 days ago").assertExists()
        // Archived routines are not offered: archiving is 55c's
        compose.onNodeWithText("Old routine").assertDoesNotExist()
    }

    @Test
    fun should_sayThereAreNoRoutines_when_noneAreActive() {
        // Given / When
        show()

        // Then
        compose.awaitText("No routines yet.")
        compose.onNodeWithText("Empty session").assertExists()
    }

    @Test
    fun should_showTheLastCompletedSessionAndOpenIt_when_oneExists() {
        // Given: two completed, the newer by completedAt wins
        rig.place(P1, "Gym")
        rig.routine("b", "Legs")
        rig.session(
            "older",
            "2026-11-07",
            routineId = "b",
            completedAt = "2026-11-07T19:00:00Z",
        )
        rig.session(
            "last",
            "2026-11-08",
            routineId = "b",
            placeId = P1,
            completedAt = "2026-11-08T19:00:00Z",
            durationSeconds = 3480,
            exercises =
                """[{"id":"x","exerciseId":"$E1","orderIndex":0,"kind":"STRENGTH","bodyweight":false,"sets":[
                {"id":"s","setIndex":0,"setType":"WORKING","reps":10,"weightKg":642,"perSide":false,"completed":true}]}]""",
        )
        show()

        // Then
        compose.awaitText("LAST COMPLETED")
        compose.onNodeWithText("Sun 8 Nov · Gym · 58 min").assertExists()
        compose.onNodeWithText("6.4 t").assertExists()

        // When
        compose.onNodeWithText("Sun 8 Nov · Gym · 58 min").performScrollTo().performClick()

        // Then
        assertEquals(listOf("last"), opened)
    }

    @Test
    fun should_sayOfflineAndWhatWaits_when_theNetworkIsGone() {
        // Given
        rig.online.value = false
        show()

        // Then
        compose.awaitText("Offline")
    }

    @Test
    fun should_sayHowManySessionsCouldNotBeRead_when_someAreBroken() {
        // Given
        rig.broken("b1")

        // When
        show()

        // Then
        compose.awaitText("1 sessions could not be read on this device.")
    }

    @Test
    fun should_previewTheRoutineWithoutSaving_when_aRoutineIsTapped() {
        // Given
        pullA()
        show()

        // When
        compose.onNodeWithText("Pull A").performClick()

        // Then: frame 02, composed but not written
        compose.awaitText("4 exercises · 11 sets · never done")
        compose.onNodeWithText("Gym").assertExists()
        compose.onNodeWithText("Deadlift").assertExists()
        compose.onNodeWithText("3 × 5 · First time — no prior working load").assertExists()
        compose.onNodeWithText("60 kg").assertExists()
        // Two lone exercises in a row are not a superset; the two that share a group are
        assertEquals(1, compose.onAllNodes(hasText("SUPERSET")).fetchSemanticsNodes().size)
        compose.onNodeWithText("Face pull").assertExists()
        compose.onNodeWithText("20 kg").assertExists()
        // No rule for a target with no reps: no reason line
        compose.onNodeWithText("3 × —").assertExists()
        compose.onNodeWithText("2 × 0:45 hold").performScrollTo().assertExists()
        compose.onNodeWithText(FOOTNOTE).performScrollTo().assertExists()
        compose.onNodeWithText("Start Pull A").assertExists()
        assertEquals(emptyMap<String, Any>(), rig.created())
        assertEquals(0, rig.queued())
    }

    @Test
    fun should_composeAgainAndSaveTheSession_when_startIsTapped() {
        // Given
        pullA()
        show()
        compose.onNodeWithText("Pull A").performClick()
        compose.awaitText("Start Pull A")

        // When
        startButton("Start Pull A").performClick()

        // Then: one draft, at the routine's place, started now, queued for sync
        compose.await { opened.isNotEmpty() }
        val (id, session) = rig.created().entries.single()
        assertEquals(listOf(id), opened)
        assertEquals(SessionStatus.DRAFT, session.status)
        assertEquals(R1, session.routineId)
        assertEquals(P1, session.placeId)
        assertEquals("2026-11-14", session.performedOn)
        assertEquals("2026-11-14T15:30:00Z", session.startedAt)
        assertEquals(4, session.exercises.size)
        assertEquals(60.0, session.exercises[0].sets[0].weightKg)
        assertEquals(1, rig.queued())
        // The sheet closes behind the session
        compose.await { compose.onAllNodes(hasText("Start Pull A")).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun should_startAtTheChosenPlace_when_thePlaceIsChanged() {
        // Given
        pullA()
        rig.place(P2, "Home")
        rig.session("done", "2026-11-11", routineId = R1)
        show()
        // Its row, not the last completed one below it
        compose.onNode(hasText("Pull A") and hasText("4 exercises · Gym · last 3 days ago")).performClick()
        compose.awaitText("Start Pull A")
        compose.onNodeWithText("4 exercises · 11 sets · last 3 days ago").assertExists()

        // When
        compose.onNodeWithText("Gym").performClick()

        // Then: a routine that names a place offers no "No place"
        compose.onNodeWithText("No place").assertDoesNotExist()

        // When
        compose.onNodeWithText("Home").performClick()
        startButton("Start Pull A").performClick()

        // Then
        compose.await { opened.isNotEmpty() }
        assertEquals(
            P2,
            rig
                .created()
                .values
                .single()
                .placeId,
        )
    }

    @Test
    fun should_offerNoPlace_when_theRoutineHasNone() {
        // Given
        rig.place(P1, "Gym")
        rig.routine(R1, "Anywhere")
        show()
        compose.onNodeWithText("Anywhere").performClick()
        compose.awaitText("Start Anywhere")

        // When
        compose.onNodeWithText("No place").performClick()

        // Then: both offered
        assertEquals(2, compose.onAllNodes(hasText("No place")).fetchSemanticsNodes().size)
        compose.onNodeWithText("Gym").assertExists()
    }

    @Test
    fun should_startAnEmptySessionAtTheUsualPlace_when_emptySessionIsStarted() {
        // Given: the newest session's place, while active
        rig.place(P1, "Gym")
        rig.place(P2, "Home")
        rig.session("s1", "2026-11-12", placeId = P2, startedAt = "2026-11-12T10:00:00Z")
        show()

        // When
        compose.onNodeWithText("Empty session").performClick()
        compose.awaitText("Start session")

        // Then
        compose.onNodeWithText("Home").assertExists()
        compose.onNodeWithText("Start creates the session on this phone; it syncs when online.").assertExists()

        // When
        compose.onNodeWithText("Start session").performClick()

        // Then
        compose.await { opened.isNotEmpty() }
        val session = rig.created().values.single()
        assertEquals(P2, session.placeId)
        assertNull(session.routineId)
        assertEquals(emptyList<Any>(), session.exercises)
        assertEquals("2026-11-14T15:30:00Z", session.startedAt)
    }

    @Test
    fun should_askFirstAndResumeTheOpenOne_when_anotherSessionIsOpen() {
        // Given
        pullA()
        openDraft()
        show()
        compose.onNodeWithText("Pull A").performClick()
        compose.awaitText("Start Pull A")

        // When
        startButton("Start Pull A").performClick()

        // Then: frame 03
        compose.awaitText("Push A is still open")
        compose
            .onNodeWithText(
                "Started today at 15:05, with 1 set logged. You can carry on with it, or start Pull A as well; " +
                    "both stay in History.",
            ).assertExists()

        compose.onNodeWithText("Start Pull A").assertDoesNotExist()

        // When
        compose.onNodeWithText("Resume Push A").performClick()

        // Then: nothing new, and the sheet does not come back
        assertEquals(listOf("open"), opened)
        assertEquals(emptyMap<String, Any>(), rig.created())
        compose.await { compose.onAllNodes(hasText("Push A is still open")).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Start Pull A").assertDoesNotExist()
    }

    @Test
    fun should_startTheSecondSession_when_startAnywayIsChosen() {
        // Given
        pullA()
        openDraft()
        show()
        compose.onNodeWithText("Pull A").performClick()
        startButton("Start Pull A").performClick()
        compose.awaitText("Push A is still open")

        // When
        compose.onNodeWithText("Start anyway").performClick()

        // Then: both stay
        compose.await { opened.isNotEmpty() }
        assertEquals(listOf(rig.created().keys.single()), opened)
    }

    @Test
    fun should_returnToTheSheetWithoutSaving_when_theGuardIsDismissed() {
        // Given
        pullA()
        openDraft()
        show()
        compose.onNodeWithText("Pull A").performClick()
        startButton("Start Pull A").performClick()
        compose.awaitText("Push A is still open")

        // When
        rig.viewModel.cancelGuard()

        // Then
        compose.awaitText("Start Pull A")
        compose.onNodeWithText("Push A is still open").assertDoesNotExist()
        assertEquals(emptyMap<String, Any>(), rig.created())
    }

    @Test
    fun should_refuseToStart_when_theRoutineIsGoneFromThisDevice() {
        // Given
        pullA()
        show()
        compose.onNodeWithText("Pull A").performClick()
        compose.awaitText("Start Pull A")

        // When: a pull deletes it while the sheet is open
        rig.deleteRoutine(R1)

        // Then
        compose.awaitText("This routine is no longer on this device.")
        startButton("Start Pull A").assertIsNotEnabled()
    }

    @Test
    fun should_sayWhyItDidNotStart_when_theWriteFails() {
        // Given
        pullA()
        rig.createFails = IllegalStateException("Disk full")
        show()
        compose.onNodeWithText("Pull A").performClick()

        // When
        startButton("Start Pull A").performClick()

        // Then: the sheet stays, with the reason
        compose.awaitText("Disk full")
        assertEquals(emptyList<String>(), opened)
    }

    @Test
    fun should_sayCouldNotStartSession_when_theFailureHasNoMessage() {
        // Given
        rig.createFails = IllegalStateException()
        show()
        compose.onNodeWithText("Empty session").performClick()

        // When
        compose.onNodeWithText("Start session").performClick()

        // Then
        compose.awaitText("Could not start session")
    }

    @Test
    fun should_startOnce_when_startIsTappedTwice() {
        // Given
        rig.createGate = CompletableDeferred()
        show()
        compose.onNodeWithText("Empty session").performClick()
        compose.awaitText("Start session")

        // When
        compose.onNodeWithText("Start session").performClick()
        compose.await { rig.creates == 1 }
        compose.onNodeWithText("Start session").assertIsNotEnabled()
        rig.viewModel.start { opened += it }
        // The sheet holds while its write is on the way
        rig.viewModel.closeSheet()
        assertNotNull(rig.viewModel.sheet.value)
        rig.createGate!!.complete(Unit)

        // Then
        compose.await { opened.isNotEmpty() }
        compose.waitForIdle()
        assertEquals(1, rig.creates)
        assertEquals(1, rig.created().size)
    }

    @Test
    fun should_resumeTheNewestOpenSession_when_twoAreOpen() {
        // Given: two drafts; the newer start wins, as useStartSession picks it
        rig.place(P1, "Gym")
        rig.routine("r0", "Push A", archived = true)
        rig.routine("r9", "Legs", archived = true)
        rig.session("old", "2026-11-13", status = "DRAFT", routineId = "r9", startedAt = "2026-11-13T09:00:00Z")
        rig.session("new", "2026-11-14", status = "DRAFT", routineId = "r0", startedAt = "2026-11-14T09:00:00Z")
        show()

        // When
        compose.awaitText("Push A")
        compose.onNodeWithText("Resume").performClick()

        // Then
        assertEquals(listOf("new"), opened)
    }

    @Test
    fun should_keepAnArchivedPlaceOnOffer_when_theRoutineStillNamesIt() {
        // Given
        rig.place(P1, "Old gym", archived = true)
        rig.place(P2, "Home")
        rig.routine(R1, "Pull A", placeId = P1)
        show()
        compose.onNodeWithText("Pull A").performClick()
        compose.awaitText("Start Pull A")

        // When
        compose.onNodeWithText("Old gym").performClick()

        // Then: the PWA's PlacePicker rule, never a silent change on open
        compose.onNodeWithText("Old gym (archived)").assertExists()
        compose.onNodeWithText("Home").assertExists()
    }

    @Test
    fun should_startWithNoPlace_when_noPlaceIsChosen() {
        // Given: the usual place would be Gym
        rig.place(P1, "Gym")
        show()
        compose.onNodeWithText("Empty session").performClick()
        compose.awaitText("Start session")

        // When
        compose.onNodeWithText("Gym").performClick()
        compose.onNodeWithText("No place").performClick()
        compose.onNodeWithText("Start session").performClick()

        // Then
        compose.await { opened.isNotEmpty() }
        assertNull(
            rig
                .created()
                .values
                .single()
                .placeId,
        )
    }

    @Test
    fun should_forgetTheChosenPlace_when_aSheetIsOpenedAgain() {
        // Given
        pullA()
        rig.place(P2, "Home")
        show()
        compose.onNodeWithText("Pull A").performClick()
        compose.awaitText("Start Pull A")
        compose.onNodeWithText("Gym").performClick()
        compose.onNodeWithText("Home").performClick()
        compose.await {
            rig.viewModel.sheet.value
                ?.placeId == P2
        }

        // When
        rig.viewModel.closeSheet()
        rig.viewModel.openRoutine(R1)

        // Then
        compose.await {
            rig.viewModel.sheet.value
                ?.placeId == P1
        }
    }

    @Test
    fun should_refuseWithTheWebsWords_when_theRoutineGoesBetweenTapAndWrite() {
        // Given
        pullA()
        show()
        rig.viewModel.openRoutine(R1)
        compose.await { rig.viewModel.sheet.value != null }
        rig.deleteRoutine(R1)
        compose.await {
            rig.viewModel.sheet.value
                ?.missing == true
        }

        // When: the button is disabled; the write path guards on its own
        rig.viewModel.start { opened += it }

        // Then
        compose.await { rig.viewModel.error != null }
        assertEquals(ROUTINE_GONE, rig.viewModel.error)
        assertEquals(0, rig.creates)
    }

    @Test
    fun should_countTheNewestDay_when_anOlderDraftOfTheRoutineIsStillOpen() {
        // Given: an open draft sorts first in history, but its day is older than the last completed one
        rig.routine("a", "Pull A")
        rig.session("old", "2026-11-05", status = "DRAFT", routineId = "a", startedAt = "2026-11-05T10:00:00Z")
        rig.session("done", "2026-11-11", routineId = "a")

        // When
        show()

        // Then
        compose.awaitText("0 exercises · No place · last 3 days ago")
    }
}
