package com.reprise.core.session

import com.reprise.core.contractDocument
import com.reprise.core.d
import com.reprise.core.decoded
import com.reprise.core.text
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

// The server and the PWA judge these same cases (contract/README.md): records agree on all three.
class PersonalRecordsContractTest {
    private val document = contractDocument("personal-records.json")

    private fun cases(key: String) = document.getValue(key).jsonArray.map { it.jsonObject }

    private val defaults =
        mapOf<String, JsonElement>(
            "id" to JsonPrimitive("set"),
            "setIndex" to JsonPrimitive(0),
            "setType" to JsonPrimitive("WORKING"),
            "perSide" to JsonPrimitive(false),
            "completed" to JsonPrimitive(true),
        )

    /** A case lists only the fields it sets; the rest are the web fixture's defaults. */
    private fun set(patch: JsonObject): ExerciseSet =
        JsonObject(defaults + patch.filterKeys { it !in CASE_KEYS }).decoded()

    private fun session(
        performedOn: String,
        set: ExerciseSet,
    ) = Session(
        performedOn = performedOn,
        status = SessionStatus.COMPLETED,
        exercises =
            listOf(
                SessionExercise(
                    id = "entry",
                    exerciseId = "bench",
                    orderIndex = 0,
                    kind = LoggingKind.STRENGTH,
                    bodyweight = false,
                    sets = listOf(set),
                ),
            ),
    )

    private fun hits(expected: JsonElement) =
        expected.jsonArray.map {
            it.jsonObject.text("type") to
                it.jsonObject.d("value")
        }

    private fun found(records: List<RecordBest>) = records.map { it.type.name to it.value }

    @Test
    fun should_matchServerRules_when_theSharedCasesRun() {
        cases("cases").forEach { c ->
            // Given
            val earlier =
                c.getValue("earlier").jsonArray.map { it.jsonObject }.map {
                    PoolSet(set(it), "bench", it["fromEarlierSession"]?.jsonPrimitive?.boolean ?: true)
                }

            // When
            val records = recordsForSet(set(c.getValue("set").jsonObject), "bench", earlier)

            // Then
            assertEquals(hits(c.getValue("expected")), found(records), c.text("name"))
        }
    }

    @Test
    fun should_estimateLikeTheServer_when_theSharedEstimatesRun() {
        cases("estimates").forEach { c ->
            // Given / When / Then
            val expected = c.getValue("expected").let { if (it is JsonNull) null else it.jsonPrimitive.double }
            assertEquals(
                expected,
                estimatedOneRepMax(c.d("weightKg"), c.getValue("reps").jsonPrimitive.int),
                c.toString(),
            )
        }
    }

    @Test
    fun should_useTheHistoricalPool_when_theSharedPoolsRun() {
        cases("pools").forEach { c ->
            // Given
            val current = session(c.text("performedOn"), set(c.getValue("set").jsonObject))
            val sessions =
                c
                    .getValue(
                        "sessions",
                    ).jsonArray
                    .map { it.jsonObject }
                    .map { session(it.text("performedOn"), set(it)) }

            // When
            val records =
                recordsForSet(set(c.getValue("set").jsonObject), "bench", poolFor(sessions, current, "bench", 0))

            // Then
            assertEquals(hits(c.getValue("expected")), found(records), c.text("name"))
        }
    }

    private companion object {
        /** Keys a case row carries beside the set's own fields. */
        val CASE_KEYS = setOf("fromEarlierSession", "performedOn")
    }
}
