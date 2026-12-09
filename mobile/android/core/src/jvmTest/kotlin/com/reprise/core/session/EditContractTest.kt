package com.reprise.core.session

import com.reprise.core.d
import com.reprise.core.decoded
import com.reprise.core.encoded
import com.reprise.core.equipment.parseRack
import com.reprise.core.progression.StepInput
import com.reprise.core.progression.StepPlace
import com.reprise.core.rows
import com.reprise.core.runCases
import com.reprise.core.text
import com.reprise.core.textOrNull
import com.reprise.core.texts
import com.reprise.core.units.WeightUnit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.test.Test

class EditContractTest {
    private fun counter(): () -> String {
        var n = 0
        return { "id-${++n}" }
    }

    private fun JsonObject.draft(): Session = getValue("draft").decoded()

    private fun JsonObject.exercise(): SessionExercise = getValue("exercise").decoded()

    private fun JsonObject.exercises(): List<SessionExercise> = getValue("exercises").decoded()

    private fun JsonObject.choice(): ExerciseChoice = getValue("choice").decoded()

    private fun JsonObject.int(key: String) = getValue(key).jsonPrimitive.int

    private fun JsonObject.now() = getValue("nowMs").jsonPrimitive.long

    private fun JsonObject.timer(): RestTimer? = (this["timer"] as? JsonObject)?.decoded()

    private fun JsonObject.defaults() =
        getValue("defaults").jsonObject.let {
            RestDefaults(
                it.getValue("betweenSets").jsonPrimitive.intOrNull,
                it.getValue("betweenExercises").jsonPrimitive.intOrNull,
            )
        }

    private fun JsonObject.stepInput(): StepInput {
        val i = getValue("input").jsonObject
        val place =
            (i["place"] as? JsonObject)?.let { p ->
                StepPlace(
                    p.text("id"),
                    p.text("name"),
                    (p["rack"] as? JsonArray)?.let(::parseRack),
                    p.texts("unreadKinds"),
                )
            }
        return StepInput(
            baseKg = i.d("baseKg"),
            bodyweight = i.getValue("bodyweight").jsonPrimitive.boolean,
            perSide = i.getValue("perSide").jsonPrimitive.boolean,
            equipment = i.textOrNull("equipment"),
            unit = WeightUnit.of(i.text("unit")),
            place = place,
            exerciseId = i.text("exerciseId"),
            sessions = i.rows(),
        )
    }

    private val run: Map<String, (JsonObject) -> JsonElement> =
        mapOf(
            "addExercise" to { c -> encoded(addExercise(c.draft(), c.choice(), counter())) },
            "liveSetIndex" to { c -> JsonPrimitive(liveSetIndex(c.exercise())) },
            "firstCurrent" to { c -> JsonPrimitive(firstCurrent(c.draft())) },
            "afterLog" to { c -> encoded(afterLog(c.draft(), c.text("exerciseId"))) },
            "moveBlock" to { c -> encoded(moveBlock(c.exercises(), c.int("from"), c.int("to"))) },
            "removeSet" to { c -> encoded(removeSet(c.exercise(), c.text("setId"))) },
            "removeExercise" to { c -> encoded(removeExercise(c.exercises(), c.text("id"))) },
            "swapExercise" to { c ->
                encoded(swapExercise(c.draft(), c.text("exerciseId"), c.choice(), counter(), c.textOrNull("equipment")))
            },
            "addWarmups" to { c ->
                encoded(addWarmups(c.exercise(), c.getValue("rungs").decoded(), counter(), c.textOrNull("equipment")))
            },
            "nextSet" to { c -> encoded(nextSet(c.getValue("sets").decoded(), counter(), c.textOrNull("equipment"))) },
            "warmupRungs" to { c ->
                val barKg = c.getValue("barKg").jsonPrimitive.doubleOrNull
                encoded(warmupRungs(c.d("workingKg"), barKg, c.stepInput()))
            },
            "restFor" to { c ->
                val kind = if (c.text("kind") == "units") RestKind.UNITS else RestKind.SETS
                JsonPrimitive(restFor(kind, c.getValue("set").decoded(), c.exercise(), c.defaults()))
            },
            "remainingMs" to { c -> JsonPrimitive(remainingMs(c.timer()!!, c.now())) },
            "pause" to { c -> encoded(pause(c.timer(), c.now())) },
            "resume" to { c -> encoded(resume(c.timer(), c.now())) },
            "adjust" to { c -> encoded(adjust(c.timer(), c.int("seconds"), c.now())) },
            "holdElapsed" to
                { c -> JsonPrimitive(elapsedSeconds((c["timer"] as? JsonObject)?.decoded<HoldTimer>(), c.now())) },
        )

    @Test
    fun should_editAsTheWebDoes_when_theSharedCasesRun() {
        runCases("session-edit.json", run)
    }

    @Test
    fun should_buildWarmupsAsTheWebDoes_when_theSharedCasesRun() {
        runCases("warmups.json", run)
    }

    @Test
    fun should_timeRestsAndHoldsAsTheWebDoes_when_theSharedCasesRun() {
        runCases("rest-duration.json", run)
    }
}
