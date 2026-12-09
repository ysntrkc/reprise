package com.reprise.app.session.history

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.reprise.app.auth.await
import com.reprise.app.auth.awaitText
import com.reprise.app.session.screen.exercise
import com.reprise.app.session.screen.session
import com.reprise.app.session.screen.set
import com.reprise.app.session.screen.uuid
import com.reprise.core.session.ExerciseFilter
import com.reprise.core.session.SessionCriteria
import com.reprise.core.session.SessionStatus
import com.reprise.core.units.WeightUnit
import com.reprise.core.units.formatTonnage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneId

private const val GYM = "00000000-0000-7000-8000-0000000000b1"
private const val HOME = "00000000-0000-7000-8000-0000000000b2"
private const val OLD = "00000000-0000-7000-8000-0000000000b3"
private const val PUSH = "00000000-0000-7000-8000-0000000000a1"
private const val LEGS = "00000000-0000-7000-8000-0000000000a2"
private const val BENCH = "00000000-0000-7000-8000-0000000000e1"
private const val PULLDOWN = "00000000-0000-7000-8000-0000000000e2"

/** Frames 20–21: History, its week groups and its filters. */
@RunWith(RobolectricTestRunner::class)
class HistoryScreenTest {
    @get:Rule val compose = createComposeRule()
    private var rig = HistoryRig()
    private val opened = mutableListOf<String>()

    @After
    fun tearDown() = rig.close()

    private fun show() {
        compose.setContent { HistoryScreen(rig.viewModel, onOpen = { opened += it }) }
        compose.await { rig.viewModel.state.value != null }
    }

    /** Push A on Friday and a session still open from Wednesday; Legs last week; a bodyweight day in October. */
    private fun weeks() {
        rig.place(GYM, "Gym")
        rig.place(HOME, "Home")
        rig.routine(PUSH, "Push A")
        rig.routine(LEGS, "Legs")
        rig.exercise(BENCH, "Bench press")
        rig.exercise(PULLDOWN, "Lat pulldown")
        rig.session(
            uuid(1),
            session(
                exercise(
                    10,
                    0,
                    List(2) { set(100 + it, it, weightKg = 100.0, reps = 5, completed = true) },
                    exerciseId = BENCH,
                ),
                exercise(
                    11,
                    1,
                    listOf(set(110, 0, weightKg = 20.0, reps = 10, completed = true)),
                    customName = "Cable fly",
                ),
                startedAt = "2026-11-13T18:00:00Z",
                status = SessionStatus.COMPLETED,
                placeId = GYM,
                routineId = PUSH,
            ).copy(performedOn = "2026-11-13", completedAt = "2026-11-13T19:05:00Z"),
        )
        rig.session(
            uuid(2),
            session(
                exercise(
                    20,
                    0,
                    listOf(set(200, 0, weightKg = 50.0, reps = 10, completed = true), set(201, 1, weightKg = 50.0)),
                    exerciseId = PULLDOWN,
                ),
                startedAt = "2026-11-11T07:10:00Z",
                placeId = GYM,
            ).copy(performedOn = "2026-11-11"),
        )
        rig.session(
            uuid(3),
            session(
                *listOf("Back squat", "Romanian deadlift", "Leg press", "Calf raise")
                    .mapIndexed { i, name ->
                        exercise(
                            30 + i,
                            i,
                            listOf(set(300 + i, 0, weightKg = 100.0, reps = 1, completed = true)),
                            customName = name,
                        )
                    }.toTypedArray(),
                startedAt = "2026-11-08T10:00:00Z",
                status = SessionStatus.COMPLETED,
                placeId = HOME,
                routineId = LEGS,
            ).copy(performedOn = "2026-11-08", completedAt = "2026-11-08T10:58:00Z"),
        )
        rig.session(
            uuid(4),
            session(
                exercise(
                    40,
                    0,
                    listOf(set(400, 0, reps = 12, completed = true)),
                    customName = "Pull-up",
                    bodyweight = true,
                ),
                startedAt = null,
                status = SessionStatus.COMPLETED,
            ).copy(performedOn = "2026-10-28"),
        )
    }

    private fun menuItem(text: String) = compose.onNode(hasText(text) and hasAnyAncestor(isPopup()))

    private fun openFilters() {
        compose.onNodeWithText("Filter").performClick()
        compose.awaitText("Filter sessions")
    }

    private fun showSessions() {
        compose.onAllNodes(hasText("Show ", substring = true)).onFirst().performClick()
        compose.await { compose.onAllNodesWithText("Filter sessions").fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun should_drawFrame20_when_sessionsSpanSeveralWeeks() {
        // Given
        weeks()

        // When
        show()

        // Then: the weeks, newest first, with their totals; the open session first in its week
        compose.awaitText("THIS WEEK")
        compose.onNodeWithText("2 sessions · 4 sets · ${formatTonnage(1700.0, WeightUnit.KG)}").assertExists()
        compose.onNodeWithText("LAST WEEK").assertExists()
        compose.onNodeWithText("1 session · 4 sets · ${formatTonnage(400.0, WeightUnit.KG)}").assertExists()
        compose.onNodeWithText("26 OCT–1 NOV").performScrollTo()
        compose.onNodeWithText("1 session · 1 set").assertExists()
        // Each row: the day, what it was, where and how long, its exercises, its totals
        compose.onNodeWithText("Push A").assertExists()
        compose.onNodeWithText("Gym · 1 h 05").assertExists()
        compose.onNodeWithText("Bench press, Cable fly").assertExists()
        compose.onNodeWithText(formatTonnage(1200.0, WeightUnit.KG)).assertExists()
        compose.onNodeWithText("3 sets").assertExists()
        compose.onNodeWithText("Fri").assertExists()
        compose.onNodeWithText("13").assertExists()
        compose.onNodeWithText("In progress").assertExists()
        compose.onNodeWithText("Gym · started 07:10").assertExists()
        compose.onNodeWithText("Lat pulldown").assertExists()
        compose.onNodeWithText("Home · 58 min").assertExists()
        compose.onNodeWithText("Back squat, Romanian deadlift, Leg press +1").assertExists()
        // A bodyweight day carries no tonnage, and with no place and no times no facts line
        compose.onNodeWithText("Pull-up").assertExists()
        val rows =
            rig.viewModel.state.value!!
                .weeks
                .flatMap { it.rows }
        assertEquals(listOf(uuid(2), uuid(1), uuid(3), uuid(4)), rows.map { it.id })
        assertEquals(listOf("Session", "Push A", "Legs", "Session"), rows.map { it.title })
        assertEquals(listOf(true, false, false, false), rows.map { it.open })
        assertEquals("", rows.last().facts)
        assertEquals(null, rows.last().tonnage)
    }

    @Test
    fun should_judgeTheWeekAndTheTimes_when_theDeviceIsAheadOfUtc() {
        // Given: Sunday 22:30 UTC is already Monday 01:30 in Istanbul
        rig.close()
        rig = HistoryRig(now = "2026-11-15T22:30:00Z", zone = ZoneId.of("Europe/Istanbul"))
        rig.routine(PUSH, "Push A")
        rig.place(HOME, "")
        rig.session(
            uuid(1),
            session(
                status = SessionStatus.COMPLETED,
                routineId = PUSH,
                startedAt = null,
            ).copy(performedOn = "2026-11-13"),
        )
        rig.session(
            uuid(2),
            session(
                exercise(20, 0, listOf(set(200, 0)), exerciseId = BENCH),
                startedAt = "2026-11-15T22:10:00Z",
                placeId = HOME,
            ).copy(performedOn = "2026-11-16"),
        )
        rig.session(
            uuid(3),
            session(status = SessionStatus.COMPLETED, startedAt = null).copy(performedOn = "2026-11-10"),
        )

        // When
        show()

        // Then: Friday is last week there, the start is read in the device's zone, and nothing empty is drawn
        compose.awaitText("LAST WEEK")
        assertEquals(
            listOf("THIS WEEK", "LAST WEEK"),
            rig.viewModel.state.value!!
                .weeks
                .map { it.label.uppercase() },
        )
        assertEquals(
            listOf("Mon", "16", "Session", "In progress", "started 01:10", "Exercise", "0 sets"),
            rowText("Mon"),
        )
        assertEquals(listOf("Tue", "10", "Session", "0 sets"), rowText("Tue"))
    }

    /** The texts a row reads out, in order. */
    private fun rowText(weekday: String) =
        compose
            .onNode(hasText(weekday) and hasClickAction())
            .fetchSemanticsNode()
            .config[SemanticsProperties.Text]
            .map { it.text }

    @Test
    fun should_nameTheFilterPlainly_when_itsPlaceOrRoutineIsGone() {
        // Given
        weeks()
        show()

        // When
        rig.viewModel.filter(SessionCriteria(placeId = uuid(70), routineId = uuid(71)))

        // Then
        compose.awaitText("No sessions match these filters.")
        compose.onNodeWithContentDescription("Remove filter: Place").assertExists()
        compose.onNodeWithContentDescription("Remove filter: Routine").assertExists()
        assertEquals(
            "Routine",
            rig.viewModel.state.value!!
                .routineLabel,
        )
    }

    @Test
    fun should_openTheDatePickerOnTheChosenMonth_when_aDayIsSet() {
        // Given
        weeks()
        show()
        rig.viewModel.filter(SessionCriteria(from = "2026-10-28"))
        openFilters()
        compose.awaitText("28/10/2026")

        // When
        compose.onNodeWithText("From").performClick()

        // Then
        compose.awaitText("October 2026")
        compose.onNodeWithText("Wednesday, October 28, 2026", substring = true).assertExists()
    }

    @Test
    fun should_openTheSession_when_aRowIsTapped() {
        // Given
        weeks()
        show()

        // When
        compose.awaitText("Push A")
        compose.onNodeWithText("Push A").performClick()
        compose.onNodeWithText("Gym · started 07:10").performClick()

        // Then
        assertEquals(listOf(uuid(1), uuid(2)), opened)
    }

    @Test
    fun should_sayHowManyCouldNotBeRead_when_rowsAreBroken() {
        // Given
        weeks()
        rig.broken(uuid(8))
        rig.broken(uuid(9))

        // When
        show()

        // Then
        compose.awaitText("2 sessions could not be read.")
    }

    @Test
    fun should_sayThereAreNoneYet_when_nothingIsLogged() {
        // Given
        rig.broken(uuid(9))

        // When
        show()

        // Then: no week, and the one unreadable row still counted
        compose.awaitText("No sessions yet.")
        compose.onNodeWithText("1 session could not be read.").assertExists()
    }

    @Test
    fun should_filterByPlace_when_aPlaceIsChosen() {
        // Given
        weeks()
        show()
        compose.awaitText("THIS WEEK")

        // When
        openFilters()
        compose.onNodeWithText("Home").performClick()

        // Then: the count follows at once, and Show closes the sheet on the matching sessions
        compose.awaitText("Show 1 session")
        showSessions()
        compose.awaitText("Back squat, Romanian deadlift, Leg press +1")
        compose.onNodeWithText("Push A").assertDoesNotExist()
        compose.onNodeWithContentDescription("Remove filter: Home").assertExists()
    }

    @Test
    fun should_dropTheFilter_when_itsChipIsTapped() {
        // Given
        weeks()
        show()
        rig.viewModel.filter(SessionCriteria(placeId = HOME))
        compose.awaitText("Legs")

        // When
        compose.onNodeWithContentDescription("Remove filter: Home").performClick()

        // Then
        compose.awaitText("Push A")
        assertEquals(SessionCriteria(), rig.viewModel.criteria.value)
    }

    @Test
    fun should_saySoAndKeepTheChips_when_noSessionMatches() {
        // Given
        weeks()
        show()

        // When
        rig.viewModel.filter(SessionCriteria(from = "2026-12-01"))

        // Then
        compose.awaitText("No sessions match these filters.")
        compose.onNodeWithContentDescription("Remove filter: From 2026-12-01").assertExists()
    }

    @Test
    fun should_showOneChipPerFilter_when_everyFilterIsSet() {
        // Given
        weeks()
        show()

        // When
        rig.viewModel.filter(
            SessionCriteria(
                from = "2026-11-01",
                to = "2026-11-30",
                placeId = GYM,
                routineId = PUSH,
                exercise = ExerciseFilter.Catalogue(BENCH),
            ),
        )

        // Then: in the PWA's order, each named
        compose.awaitText("From 2026-11-01")
        val chips =
            compose
                .onAllNodes(hasContentDescription("Remove filter: ", substring = true))
                .fetchSemanticsNodes()
                .map { it.config[SemanticsProperties.ContentDescription].single() }
        assertEquals(
            listOf("Gym", "Push A", "Bench press", "From 2026-11-01", "To 2026-11-30").map { "Remove filter: $it" },
            chips,
        )
    }

    @Test
    fun should_nameACustomExercise_when_itIsTheFilter() {
        // Given
        weeks()
        show()

        // When: matched without regard to case, as the PWA does
        rig.viewModel.filter(SessionCriteria(exercise = ExerciseFilter.Custom("cable FLY")))

        // Then
        compose.awaitText("Bench press, Cable fly")
        compose.onNodeWithContentDescription("Remove filter: cable FLY").assertExists()
        compose.onNodeWithText("Legs").assertDoesNotExist()
    }

    @Test
    fun should_filterByRoutine_when_oneIsPickedFromTheMenu() {
        // Given
        weeks()
        show()
        openFilters()

        // When
        compose.onNodeWithText("Any routine").performClick()
        menuItem("Legs").performClick()

        // Then
        compose.awaitText("Show 1 session")
        assertEquals(LEGS, rig.viewModel.criteria.value.routineId)
        // And Any routine takes it off again
        compose.onNodeWithText("Routine").performClick()
        menuItem("Any routine").performClick()
        compose.await { rig.viewModel.criteria.value.routineId == null }
    }

    @Test
    fun should_filterByExercise_when_oneIsPicked() {
        // Given
        weeks()
        show()
        openFilters()

        // When: the field opens the exercise picker
        compose.onNodeWithText("Any exercise").performClick()
        compose.onNode(hasText("Exercise") and isHeading()).assertExists()
        compose.onNodeWithText("Search exercises").performTextInput("Bench")
        compose.awaitText("Bench press")
        compose.onNodeWithText("Bench press").performClick()

        // Then: back in the sheet, the exercise named
        compose.awaitText("Filter sessions")
        compose.awaitText("Show 1 session")
        // The field and the chip behind the sheet both name it
        compose.await { compose.onAllNodesWithText("Bench press").fetchSemanticsNodes().size == 2 }
        assertEquals(
            "Bench press",
            rig.viewModel.state.value!!
                .exerciseLabel,
        )
        assertEquals(ExerciseFilter.Catalogue(BENCH), rig.viewModel.criteria.value.exercise)
    }

    @Test
    fun should_filterByACustomName_when_oneIsTyped() {
        // Given
        weeks()
        show()
        openFilters()
        compose.onNodeWithText("Any exercise").performClick()

        // When
        compose.onNodeWithText("Search exercises").performTextInput("Leg press")
        compose.onNodeWithText("Add “Leg press” by name").performClick()

        // Then
        compose.awaitText("Show 1 session")
        assertEquals(ExerciseFilter.Custom("Leg press"), rig.viewModel.criteria.value.exercise)
    }

    @Test
    fun should_filterFromADay_when_oneIsPicked() {
        // Given
        weeks()
        show()
        openFilters()

        // When
        compose.onNodeWithText("From").performClick()
        compose.onNodeWithText("Monday, November 9, 2026", substring = true).performClick()
        compose.onNodeWithText("OK").performClick()

        // Then: the field shows the day, and only this week is left
        compose.awaitText("09/11/2026")
        compose.awaitText("Show 2 sessions")
        assertEquals("2026-11-09", rig.viewModel.criteria.value.from)
    }

    @Test
    fun should_filterToADay_when_oneIsPicked() {
        // Given
        weeks()
        show()
        openFilters()

        // When
        compose.onNodeWithText("To").performClick()
        compose.onNodeWithText("Sunday, November 8, 2026", substring = true).performClick()
        compose.onNodeWithText("OK").performClick()

        // Then
        compose.awaitText("08/11/2026")
        compose.awaitText("Show 2 sessions")
        assertEquals("2026-11-08", rig.viewModel.criteria.value.to)
    }

    @Test
    fun should_clearEveryFilter_when_clearAllIsTapped() {
        // Given
        weeks()
        show()
        rig.viewModel.filter(SessionCriteria(placeId = GYM, from = "2026-11-12"))
        openFilters()
        compose.awaitText("Show 1 session")

        // When
        compose.onNodeWithText("Clear all").performClick()

        // Then
        compose.awaitText("Show 4 sessions")
        assertEquals(SessionCriteria(), rig.viewModel.criteria.value)
        // And Any is the place again
        compose.onNodeWithText("Gym").performClick()
        compose.onNodeWithText("Any").performClick()
        compose.await { rig.viewModel.criteria.value.placeId == null }
    }

    @Test
    fun should_offerActivePlacesAndTheChosenArchivedOne_when_filtering() {
        // Given: an archived place a session was logged at
        weeks()
        rig.place(OLD, "Old gym", archived = true)
        show()
        openFilters()

        // Then: not offered while nothing chose it
        compose.onNodeWithText("Old gym").assertDoesNotExist()

        // When: an active place is chosen, it is offered once
        compose.onNodeWithText("Gym").performClick()
        compose.awaitText("Show 2 sessions")
        compose.onNodeWithText("Gym (archived)").assertDoesNotExist()
        rig.viewModel.filter(SessionCriteria(placeId = OLD))

        // Then: kept, so the choice can be seen and undone
        compose.awaitText("Old gym (archived)")
        compose.awaitText("Show 0 sessions")
    }
}
