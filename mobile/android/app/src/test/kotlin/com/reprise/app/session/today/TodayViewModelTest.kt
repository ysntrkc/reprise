package com.reprise.app.session.today

import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.reprise.app.auth.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneId
import kotlin.time.Instant

private const val STAMP = "2026-12-07T22:00:00Z"
private const val LOCAL_DAY = "2026-12-08"
private const val ROUTINE = "00000000-0000-7000-8000-0000000000a1"
private const val EXERCISE = "00000000-0000-7000-8000-0000000000e1"

@RunWith(RobolectricTestRunner::class)
class TodayViewModelTest {
    @get:Rule val compose = createComposeRule()
    private val rig = TodayRig(Instant.parse(STAMP), ZoneId.of("Europe/Istanbul"))
    private val viewModel = rig.viewModel

    @After
    fun tearDown() = rig.close()

    @Test
    fun should_fileTheEmptySessionOnTheLocalDay_when_startingAtOneAmInIstanbul() {
        // Given
        compose.await { viewModel.state.value != null }

        // When
        viewModel.openEmpty()
        var opened: String? = null
        viewModel.start { opened = it }

        // Then
        compose.await { opened != null }
        val session = rig.created().getValue(checkNotNull(opened))
        assertEquals(LOCAL_DAY, session.performedOn)
        assertEquals(STAMP, session.startedAt)
        assertEquals(1, rig.queued())
    }

    @Test
    fun should_useTheLocalDayForPreviewAndStart_when_startingFromARoutineAtOneAmInIstanbul() {
        // Given: the completed session falls after the UTC day but on the local day.
        rig.exercise(EXERCISE, "Bench")
        rig.routine(
            ROUTINE,
            "Push",
            entries = """[{"exerciseId":"$EXERCISE","kind":"STRENGTH","targetSets":1,"targetReps":"5"}]""",
        )
        rig.session(
            "previous",
            LOCAL_DAY,
            routineId = ROUTINE,
            exercises =
                """[{"id":"entry","exerciseId":"$EXERCISE","orderIndex":0,"kind":"STRENGTH","sets":[
                {"id":"set","setIndex":0,"setType":"WORKING","reps":5,"weightKg":60,"completed":true}]}]""",
        )
        compose.await { viewModel.state.value != null }

        // When
        viewModel.openRoutine(ROUTINE)
        compose.await {
            viewModel.sheet.value
                ?.groups
                ?.isNotEmpty() == true
        }
        val preview = checkNotNull(viewModel.sheet.value).groups.single().single()
        var opened: String? = null
        viewModel.start { opened = it }

        // Then
        compose.await { opened != null }
        val session = rig.created().getValue(checkNotNull(opened))
        assertEquals(LOCAL_DAY, session.performedOn)
        assertEquals(STAMP, session.startedAt)
        assertEquals(60.0, session.exercises.single().targetWeightKg)
        assertEquals("Held — last session had no numeric target to judge", preview.reason)
        assertEquals(1, rig.queued())
    }
}
