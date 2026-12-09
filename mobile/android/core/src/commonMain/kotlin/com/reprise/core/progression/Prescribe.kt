package com.reprise.core.progression

import com.reprise.core.MirrorRow
import com.reprise.core.equipment.parseRack
import com.reprise.core.equipment.unreadKinds
import com.reprise.core.lenient
import com.reprise.core.requiredString
import com.reprise.core.string
import com.reprise.core.strings
import com.reprise.core.text
import com.reprise.core.units.WeightUnit
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/*
 * The next session's load for one routine entry. Port of `web/src/features/progression/prescribe.ts`.
 */

/** [unit] is the account's display unit, supplied by the caller; this never reads storage. */
data class PrescriptionContext(
    val routineId: String,
    val routineEntries: List<JsonObject>,
    val placeId: String?,
    val sessions: List<MirrorRow>,
    val places: List<MirrorRow>,
    val exercises: List<MirrorRow>,
    val unit: WeightUnit,
)

private fun none(reason: Reason = Reason.NoRule) = Prescription(Rule.NONE, reason = reason)

private fun JsonObject.isTrue(key: String) =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull == true

/**
 * The catalogue row's equipment, or null when the row does not read as an exercise: the web's
 * `parseExercise` refuses a row without a name or with a field of the wrong type.
 */
private fun equipmentOf(row: MirrorRow): String? =
    lenient {
        val data = row.data
        if (data.requiredString("name").isEmpty()) return@lenient null
        listOf(
            "force",
            "level",
            "mechanic",
            "category",
            "source",
            "ownerId",
            "defaultKind",
            "licenseCode",
            "licenseAuthor",
            "sourceUrl",
        ).forEach { data.string(it) }
        listOf("primaryMuscles", "secondaryMuscles", "instructions", "imagePaths").forEach { data.strings(it) }
        data.string("equipment")
    }

private fun pyramidBase(
    entry: HistoryEntry,
    count: Int,
    bodyweight: Boolean,
): List<Double>? {
    val weights = entry.countedSets.take(count).map { it.weightKg }
    val usable = weights.size == count && weights.none { it == null || (!bodyweight && it <= 0) }
    return if (usable) weights.map { it!! } else null
}

private class Prescriber(
    val entry: JsonObject,
    val context: PrescriptionContext,
    val selected: RuleChoice,
    val exerciseId: String,
    val latest: HistoryEntry,
    val history: History,
) {
    val bodyweight = entry.isTrue("bodyweight")
    private val placeRow = context.placeId?.let { id -> context.places.firstOrNull { it.id == id } }
    private val equipment = context.exercises.firstOrNull { it.id == exerciseId }?.let(::equipmentOf)

    fun stepInput(
        baseKg: Double,
        perSide: Boolean = latest.perSide,
    ) = StepInput(
        baseKg = baseKg,
        bodyweight = bodyweight,
        perSide = perSide,
        equipment = equipment,
        unit = context.unit,
        place = placeRow?.let(::stepPlace),
        exerciseId = exerciseId,
        sessions = context.sessions,
    )

    private fun stepPlace(row: MirrorRow): StepPlace {
        val data = row.data
        val name = (data["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "this place"
        val described = (data["mode"] as? JsonPrimitive)?.takeIf { it.isString }?.content == "DESCRIBED"
        return StepPlace(
            row.id,
            name,
            if (described) parseRack(data["equipment"]) else null,
            unreadKinds(data["equipment"]),
        )
    }

    fun evidence(
        reason: Reason,
        streak: Int,
    ) = Evidence(latest.performedOn, latest.countedSets, reason.stepSource, streak)

    fun pyramid(): Prescription {
        val setReps = selected.setReps!!
        val base = pyramidBase(latest, setReps.size, bodyweight)
        if (bodyweight && base?.all { it == 0.0 } == true) return none()
        val verdict = judgePyramid(latest)
        if (base == null) {
            // No full per-set base: loads come from last values. A short session is still a miss, not "first time".
            val cause = (verdict as? Verdict.Miss)?.cause as? MissCause.ShortSets
            val reason = if (cause != null) Reason.HoldMiss(cause, 0) else Reason.FirstTime
            return Prescription(Rule.PYRAMID, reason = reason)
        }
        val streak = pyramidMissStreak(history.entries, base)
        val deload = verdict is Verdict.Miss && streak >= 3
        val steps =
            when {
                verdict is Verdict.Hit -> base.map { stepUp(stepInput(it)) }
                deload -> base.map { stepDownOne(stepInput(it)) }
                else -> emptyList()
            }
        val moved = steps.filterIsInstance<StepResult.Step>().takeIf { it.size == steps.size }?.map { it.weightKg }
        val top = steps.firstOrNull { it is StepResult.TopOfRack } as StepResult.TopOfRack?
        val firstSource = (steps.firstOrNull() as? StepResult.Step)?.source
        val (weights, reason) =
            when {
                verdict is Verdict.Hit && top != null -> {
                    base to Reason.TopOfRack(top.placeName)
                }

                verdict is Verdict.Hit && moved != null -> {
                    moved to Reason.PyramidUp(base, moved, latest.targetSetReps!!, latest.performedOn, firstSource!!)
                }

                verdict is Verdict.Hit -> {
                    base to Reason.Unjudged
                }

                deload && moved != null -> {
                    moved to Reason.PyramidDeload(base, moved, firstSource)
                }

                deload -> {
                    base to Reason.HoldMiss((verdict as Verdict.Miss).cause, streak, atFloor = true)
                }

                verdict is Verdict.Miss -> {
                    base to Reason.HoldMiss(verdict.cause, streak)
                }

                else -> {
                    base to Reason.Unjudged
                }
            }
        return Prescription(Rule.PYRAMID, setWeightsKg = weights, reason = reason, evidence = evidence(reason, streak))
    }

    fun scalar(template: Int?): Prescription {
        val rule = selected.rule
        val base = baseWeight(history.entries)
        if (rule != Rule.TIME && base is BaseWeight.Mixed) return none(Reason.MixedWeights)
        val verdict = judge(rule, latest)
        val streakBase =
            if (rule == Rule.TIME) latest.targetDurationSeconds?.toDouble() else (base as? BaseWeight.Base)?.weightKg
        val streak = streakBase?.let { missStreak(rule, history.entries, it) } ?: 0
        val baseKg = (base as? BaseWeight.Base)?.weightKg
        val input = stepInput(baseKg ?: 0.0, perSide = (base as? BaseWeight.Base)?.from?.perSide ?: latest.perSide)
        val up = { stepUp(input) }
        val down = { stepDown(input) }
        var decision =
            when {
                rule == Rule.TIME -> {
                    time(entry.text("kind") == "CARDIO", latest, verdict, streak, selected.durationSeconds!!)
                }

                baseKg == null -> {
                    val noStep = { StepResult.Floor(StepSource.Default(equipment)) }
                    val reps =
                        if (rule ==
                            Rule.DOUBLE
                        ) {
                            double(0.0, selected.lo!!, selected.hi!!, latest, verdict, 0, noStep, noStep).reps
                        } else {
                            template
                        }
                    Decision(null, reps, null, Reason.FirstTime)
                }

                bodyweight && baseKg == 0.0 && rule == Rule.LINEAR -> {
                    return none()
                }

                rule == Rule.LINEAR -> {
                    linear(baseKg, selected.reps!!, latest, verdict, streak, up, down)
                }

                else -> {
                    double(baseKg, selected.lo!!, selected.hi!!, latest, verdict, streak, up, down)
                }
            }
        if (bodyweight && decision.weightKg == 0.0) decision = decision.copy(weightKg = null)
        return Prescription(
            rule,
            decision.weightKg,
            null,
            decision.reps,
            decision.durationSeconds,
            decision.reason,
            evidence(decision.reason, streak),
        )
    }
}

private fun compute(
    entry: JsonObject,
    context: PrescriptionContext,
): Prescription {
    val selected = ruleFor(entry)
    if (selected.rule == Rule.NONE) return none()
    val exerciseId = entry.text("exerciseId")!!
    if (context.routineEntries.count { it.text("exerciseId") == exerciseId } > 1) return none(Reason.RepeatedExercise)
    val history = historyFor(context.sessions, context.routineId, exerciseId)
    if (history.repeated) return none(Reason.RepeatedExercise)
    val template =
        when (selected.rule) {
            Rule.LINEAR -> selected.reps
            Rule.DOUBLE -> selected.lo
            else -> null
        }
    val latest =
        history.entries.firstOrNull()
            ?: return Prescription(
                selected.rule,
                reps = template,
                durationSeconds = if (selected.rule == Rule.TIME) selected.durationSeconds else null,
                reason = Reason.FirstTime,
            )
    val prescriber = Prescriber(entry, context, selected, exerciseId, latest, history)
    return if (selected.rule == Rule.PYRAMID) prescriber.pyramid() else prescriber.scalar(template)
}

/** Never throws: a prescription that cannot be made is "no rule", and the session composes without one. */
fun prescribe(
    entry: JsonObject,
    context: PrescriptionContext,
): Prescription =
    try {
        compute(entry, context)
    } catch (_: RuntimeException) {
        none()
    }
