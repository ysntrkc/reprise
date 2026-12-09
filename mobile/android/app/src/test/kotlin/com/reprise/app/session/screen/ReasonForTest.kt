package com.reprise.app.session.screen

import com.reprise.core.MirrorRow
import com.reprise.core.session.LoggingKind
import com.reprise.core.session.StartMirrors
import com.reprise.core.units.WeightUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Port of `web/src/features/progression/usePrescriptionReason.ts` and the text `PrescriptionReason.tsx` shows. */
class ReasonForTest {
    private val e1 = uuid(101)
    private val routine =
        MirrorRow(
            uuid(201),
            Json
                .parseToJsonElement(
                    """{"name":"Push","exercises":[{"exerciseId":"$e1","orderIndex":0,""" +
                        """"kind":"STRENGTH","targetSets":3,"targetReps":"5","targetWeightKg":60}]}""",
                ).jsonObject,
        )
    private val mirrors = StartMirrors(emptyList(), emptyList(), emptyList(), WeightUnit.KG)
    private val sessionId = uuid(300)

    private fun composed(
        targetWeightKg: Double? = 60.0,
        targetReps: Int? = 5,
        exerciseId: String? = e1,
    ) = exercise(1, 0, listOf(set(2)), exerciseId = exerciseId, targetSets = 3, targetReps = targetReps)
        .copy(targetWeightKg = targetWeightKg)

    private fun text(
        exercise: com.reprise.core.session.SessionExercise,
        routineRow: MirrorRow? = routine,
    ) = reasonText(
        reasonFor(sessionId, session(exercise, routineId = routineRow?.id ?: uuid(999)), exercise, routineRow, mirrors),
        WeightUnit.KG,
    )

    @Test
    fun should_giveTheReason_when_todaysPrescriptionMatchesTheFrozenOne() {
        // Given / When / Then
        assertEquals("First time — no prior working load", text(composed()))
    }

    @Test
    fun should_sayWhatChanged_when_theFrozenTargetDrifted() {
        // Given: a first-time prescription carries no load of its own; PrescriptionReason.tsx says "no load" too
        // When / Then
        assertEquals(
            "Prescribed 70 kg when this session was opened. History, the routine, the place's equipment or your " +
                "display unit has changed since; today it would be no load.",
            text(composed(targetWeightKg = 70.0)),
        )
        assertEquals(
            "Prescribed 70 kg, 6 reps when this session was opened. History, the routine, the place's equipment or " +
                "your display unit has changed since; today it would be no load, 5 reps.",
            text(composed(targetWeightKg = 70.0, targetReps = 6)),
        )
    }

    @Test
    fun should_sayNothing_when_noRoutineOrEntryBacksTheExercise() {
        // Given / When / Then
        assertNull(text(composed(), routineRow = null))
        assertNull(text(composed(exerciseId = null)))
        assertNull(text(composed(exerciseId = uuid(102))))
    }

    @Test
    fun should_sayNothing_when_aSessionFromBeforeFrozenTargetsCannotBeJudged() {
        // Given: a routine whose prescription has a weight, against a session that froze none
        val loaded =
            MirrorRow(
                uuid(202),
                Json
                    .parseToJsonElement(
                        """{"exercises":[{"exerciseId":"$e1","orderIndex":0,"kind":"STRENGTH","targetSets":3,"targetReps":"5"}]}""",
                    ).jsonObject,
            )
        val history =
            MirrorRow(
                uuid(400),
                Json
                    .parseToJsonElement(
                        """{"performedOn":"2026-11-10","status":"COMPLETED","exercises":[{"id":"${uuid(401)}",""" +
                            """"exerciseId":"$e1","orderIndex":0,"kind":"STRENGTH","bodyweight":false,"sets":[""" +
                            (0..2).joinToString(",") {
                                """{"id":"${uuid(
                                    410 + it,
                                )}","setIndex":$it,"setType":"WORKING","reps":5,"weightKg":50,""" +
                                    """"perSide":false,"completed":true}"""
                            } + "]}]}",
                    ).jsonObject,
            )
        val exercise = composed(targetWeightKg = null)

        // When
        val result =
            reasonFor(
                sessionId,
                session(exercise, routineId = loaded.id),
                exercise,
                loaded,
                mirrors.copy(sessions = listOf(history)),
            )

        // Then
        assertNull(reasonText(result, WeightUnit.KG))
    }

    @Test
    fun should_sayNothing_when_aRepRangeSessionFrozeNoReps() {
        // Given: an 8–12 range is the double rule, and a legacy session froze no reps
        val range =
            MirrorRow(
                uuid(204),
                Json
                    .parseToJsonElement(
                        """{"exercises":[{"exerciseId":"$e1","orderIndex":0,"kind":"STRENGTH","targetSets":3,"targetReps":"8-12"}]}""",
                    ).jsonObject,
            )

        // When / Then
        assertNull(text(composed(targetWeightKg = null, targetReps = null), range))
    }

    @Test
    fun should_judgeTheTime_when_aHoldIsTimed() {
        // Given: a TIME rule, the session froze the routine's own duration and the rule now says the same
        val timed =
            MirrorRow(
                uuid(203),
                Json
                    .parseToJsonElement(
                        """{"exercises":[{"exerciseId":"$e1","orderIndex":0,"kind":"HOLD","targetSets":3,"targetDurationSeconds":60}]}""",
                    ).jsonObject,
            )
        val exercise =
            exercise(
                1,
                0,
                listOf(set(2)),
                exerciseId = e1,
                kind = LoggingKind.HOLD,
                targetSets = 3,
                targetDurationSeconds = 60,
            )

        // When
        val shown =
            reasonText(
                reasonFor(sessionId, session(exercise, routineId = timed.id), exercise, timed, mirrors),
                WeightUnit.KG,
            )

        // Then: a first time at the routine's own duration is a match
        assertEquals("First time — no prior working load", shown)
    }
}
