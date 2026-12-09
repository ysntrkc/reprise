@file:OptIn(ExperimentalSerializationApi::class)

package com.reprise.core.progression

import com.reprise.core.session.splitTargetReps
import com.reprise.core.text
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/*
 * Which rule a routine entry follows, and what each rule decides. Port of
 * `web/src/features/progression/rules.ts`. A routine entry is read as the raw document it is.
 */

@Serializable
data class RuleChoice(
    val rule: Rule,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val lo: Int? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val hi: Int? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val reps: Int? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val setReps: List<Int>? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val durationSeconds: Int? = null,
)

private val NO_RULE = RuleChoice(Rule.NONE)
private val RANGE = Regex("^(\\d+)-(\\d+)$")

fun ruleFor(entry: JsonObject): RuleChoice {
    val exerciseId = entry.text("exerciseId")
    if (exerciseId.isNullOrEmpty() || (entry["customName"] ?: JsonNull) !is JsonNull) return NO_RULE
    val kind = entry.text("kind")
    val perSet = entry["targetSetReps"]
    if (perSet is JsonArray) {
        if (kind != "STRENGTH" || perSet.isEmpty()) return NO_RULE
        val setReps = perSet.map { splitTargetReps((it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content).reps }
        return if (setReps.all { it != null }) RuleChoice(Rule.PYRAMID, setReps = setReps.map { it!! }) else NO_RULE
    }
    if (kind == "STRENGTH") {
        val text = entry.text("targetReps")
        splitTargetReps(text).reps?.let { return RuleChoice(Rule.LINEAR, reps = it) }
        RANGE.find(text ?: "")?.let { match ->
            val lo = splitTargetReps(match.groupValues[1]).reps
            val hi = splitTargetReps(match.groupValues[2]).reps
            if (lo != null && hi != null && lo < hi) return RuleChoice(Rule.DOUBLE, lo = lo, hi = hi)
        }
    }
    val seconds = (entry["targetDurationSeconds"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
    if ((kind == "HOLD" || kind == "CARDIO") && seconds != null && seconds == floor(seconds) && seconds > 0) {
        return RuleChoice(Rule.TIME, durationSeconds = seconds.toInt())
    }
    return NO_RULE
}

/** What a rule decides for the next session. */
data class Decision(
    val weightKg: Double?,
    val reps: Int?,
    val durationSeconds: Int?,
    val reason: Reason,
)

/** Three misses in a row at one base call for a deload. */
private const val DELOAD_STREAK = 3

fun linear(
    baseKg: Double,
    targetReps: Int,
    latest: HistoryEntry,
    verdict: Verdict,
    streak: Int,
    up: () -> StepResult,
    down: () -> StepResult,
): Decision {
    val hold = { reason: Reason -> Decision(baseKg, targetReps, null, reason) }
    if (verdict is Verdict.Unjudged) return hold(Reason.Unjudged)
    if (verdict is Verdict.Miss) {
        if (streak < DELOAD_STREAK) return hold(Reason.HoldMiss(verdict.cause, streak))
        val step = down()
        if (step is StepResult.Step) {
            return Decision(
                step.weightKg,
                targetReps,
                null,
                Reason.Deload(baseKg, step.weightKg, "kg", step.source),
            )
        }
        return hold(Reason.HoldMiss(verdict.cause, streak, atFloor = true))
    }
    return when (val step = up()) {
        is StepResult.TopOfRack -> {
            hold(Reason.TopOfRack(step.placeName))
        }

        is StepResult.Step -> {
            val reps = latest.countedSets.sumOf { it.reps ?: 0 }
            Decision(
                step.weightKg,
                targetReps,
                null,
                Reason.LinearUp(baseKg, step.weightKg, reps, latest.performedOn, step.source),
            )
        }

        is StepResult.Floor -> {
            hold(Reason.Unjudged)
        }
    }
}

fun double(
    baseKg: Double,
    lo: Int,
    hi: Int,
    latest: HistoryEntry,
    verdict: Verdict,
    streak: Int,
    up: () -> StepResult,
    down: () -> StepResult,
): Decision {
    if (verdict is Verdict.Unjudged) return Decision(baseKg, lo, null, Reason.Unjudged)
    if (verdict is Verdict.Miss) {
        if (streak >= DELOAD_STREAK) {
            val step = down()
            if (step is StepResult.Step) {
                return Decision(
                    step.weightKg,
                    lo,
                    null,
                    Reason.Deload(baseKg, step.weightKg, "kg", step.source),
                )
            }
        }
        val reps = min(hi, max(lo, latest.targetReps ?: lo))
        return Decision(baseKg, reps, null, Reason.HoldMiss(verdict.cause, streak, atFloor = streak >= DELOAD_STREAK))
    }
    val lowest = latest.countedSets.minOf { it.reps ?: 0 }
    if (lowest >= hi) {
        if (latest.bodyweight && baseKg == 0.0) return Decision(null, hi, null, Reason.TopOfRangeBodyweight)
        return when (val step = up()) {
            is StepResult.TopOfRack -> {
                Decision(baseKg, hi, null, Reason.TopOfRack(step.placeName))
            }

            is StepResult.Step -> {
                Decision(
                    step.weightKg,
                    lo,
                    null,
                    Reason.DoubleWeightUp(baseKg, step.weightKg, lo, hi, step.source),
                )
            }

            is StepResult.Floor -> {
                Decision(baseKg, hi, null, Reason.Unjudged)
            }
        }
    }
    val reps = min(hi, max(lo, lowest + 1))
    return Decision(baseKg, reps, null, Reason.DoubleRepsUp(lowest, reps, lo, hi))
}

/** A hold steps 5 s, cardio 60 s; a deload is 90 % rounded down to the step. */
fun time(
    cardio: Boolean,
    latest: HistoryEntry,
    verdict: Verdict,
    streak: Int,
    templateSeconds: Int,
): Decision {
    val step = if (cardio) 60 else 5
    val base = latest.targetDurationSeconds ?: return Decision(null, null, templateSeconds, Reason.Unjudged)
    return when (verdict) {
        Verdict.Hit -> {
            Decision(null, null, base + step, Reason.TimeUp(base, base + step))
        }

        is Verdict.Miss -> {
            val lower = floor(base * 0.9 / step).toInt() * step
            if (streak >= DELOAD_STREAK && lower in 1 until base) {
                Decision(null, null, lower, Reason.Deload(base.toDouble(), lower.toDouble(), "s", null))
            } else {
                Decision(null, null, base, Reason.HoldMiss(verdict.cause, streak, atFloor = streak >= DELOAD_STREAK))
            }
        }

        Verdict.Unjudged -> {
            Decision(null, null, base, Reason.Unjudged)
        }
    }
}
