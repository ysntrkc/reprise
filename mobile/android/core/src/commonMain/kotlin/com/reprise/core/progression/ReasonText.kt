package com.reprise.core.progression

import com.reprise.core.jsRound
import com.reprise.core.jsString
import com.reprise.core.units.WeightUnit
import com.reprise.core.units.formatWeight
import com.reprise.core.units.toDisplay

/*
 * The reason line under a prescription, in the web's words. Port of
 * `web/src/features/progression/reason.ts`.
 */

fun formatStepSource(source: StepSource): String =
    when (source) {
        is StepSource.Rack -> {
            val rung = source.rung
            if (rung ==
                null
            ) {
                "loadable at ${source.placeName}"
            } else {
                "Next rung on this rack: ${jsString(rung.value)} ${rung.unit.label}"
            }
        }

        is StepSource.Learned -> {
            "learned from ${source.sessions} sessions here"
        }

        is StepSource.Default -> {
            if (source.unit == WeightUnit.LB) {
                "Usual 5 lb step for ${source.equipment ?: "this exercise"}, from your display unit."
            } else {
                "usual step for ${source.equipment ?: "this exercise"}"
            }
        }
    }

private fun missed(cause: MissCause): String =
    when (cause) {
        MissCause.ZeroSets -> {
            "no working sets completed"
        }

        is MissCause.Uncompleted -> {
            "set ${cause.setNumber} was not completed"
        }

        is MissCause.ShortSets -> {
            "${cause.completed} of ${cause.target} sets completed"
        }

        is MissCause.RepsBelow -> {
            "set ${cause.setNumber}: ${cause.reps ?: "no numeric reps"} below ${cause.target}"
        }

        is MissCause.DurationBelow -> {
            val seconds = cause.seconds ?: "no duration"
            "set ${cause.setNumber}: $seconds s below ${cause.target} s"
        }
    }

private fun deltaKg(
    from: Double,
    to: Double,
) = (jsRound(to * 1000) - jsRound(from * 1000)) / 1000

private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

/** `2026-09-05` as "5 Sep". */
private fun formatDate(value: String): String {
    val (_, month, day) = value.split('-').map(String::toInt)
    return "$day ${MONTHS[month - 1]}"
}

private fun signed(
    kg: Double,
    unit: WeightUnit,
) = formatWeight(kg, unit, signed = true)

fun formatReason(
    reason: Reason,
    unit: WeightUnit = WeightUnit.KG,
): String =
    when (reason) {
        is Reason.LinearUp -> {
            val delta = signed(deltaKg(reason.fromKg, reason.toKg), unit)
            "$delta — all ${reason.reps} reps at ${formatWeight(reason.fromKg, unit)} on ${formatDate(reason.date)}"
        }

        is Reason.PyramidUp -> {
            val deltas = reason.fromKg.indices.map { deltaKg(reason.fromKg[it], reason.toKg[it]) }
            val same = deltas.all { toDisplay(it, unit) == toDisplay(deltas[0], unit) }
            val action = if (same) "${signed(deltas[0], unit)} each set" else "Up one step each set"
            "$action — hit ${reason.reps.joinToString(" / ")} on ${formatDate(reason.date)}"
        }

        is Reason.DoubleRepsUp -> {
            "${reason.to} reps — within ${reason.lo}–${reason.hi}"
        }

        is Reason.DoubleWeightUp -> {
            "${signed(deltaKg(reason.fromKg, reason.toKg), unit)} — reached ${reason.hi} reps; reset to ${reason.lo}"
        }

        is Reason.TimeUp -> {
            "+${reason.toSeconds - reason.fromSeconds} s — completed the time target"
        }

        is Reason.HoldMiss -> {
            val floor = if (reason.atFloor == true) "already at the lightest; " else ""
            "Hold — $floor${missed(reason.cause)}"
        }

        is Reason.Deload -> {
            val kg = reason.unit == "kg"
            val figure = { value: Double -> jsString(if (kg) toDisplay(value, unit) else value) }
            val label = if (kg) unit.label else reason.unit
            "Deload from ${figure(reason.from)} to ${figure(reason.to)} $label after three misses"
        }

        is Reason.PyramidDeload -> {
            "Deload every set one step after three misses"
        }

        is Reason.TopOfRack -> {
            "At the top of the described rack at ${reason.placeName}"
        }

        Reason.TopOfRangeBodyweight -> {
            "Top of range — add load or a harder variation"
        }

        Reason.Unjudged -> {
            "Held — last session had no numeric target to judge"
        }

        Reason.FirstTime -> {
            "First time — no prior working load"
        }

        Reason.MixedWeights -> {
            "No straight-set prescription — mixed weights last time"
        }

        Reason.RepeatedExercise -> {
            "No progression — exercise appears more than once"
        }

        Reason.NoRule -> {
            "No progression rule for this target"
        }
    }
