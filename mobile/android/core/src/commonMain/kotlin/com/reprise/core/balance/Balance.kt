package com.reprise.core.balance

import com.reprise.core.CalendarDate
import com.reprise.core.MirrorRow
import com.reprise.core.boolean
import com.reprise.core.dayNumber
import com.reprise.core.exercise.jsTrim
import com.reprise.core.lenient
import com.reprise.core.objects
import com.reprise.core.parseIsoDate
import com.reprise.core.requiredString
import com.reprise.core.string
import com.reprise.core.strings
import kotlinx.serialization.json.JsonObject

enum class BalanceWindow(
    val days: Int,
) {
    SEVEN_DAYS(7),
    TWENTY_EIGHT_DAYS(28),
}

data class RankedMuscle(
    val muscle: String,
    val setsPerWeek: Double,
)

data class Balance(
    val ranked: List<RankedMuscle>,
    val notTrained: List<String>,
    val unattributedSetsPerWeek: Double,
    val sessionsCounted: Int,
)

private val COUNTED_TYPES = setOf("WORKING", "DROP", "FAILURE")

internal data class HardSetEntry(
    val exerciseId: String?,
    val sets: List<JsonObject>,
)

/** Hard sets per week over the selected span of local calendar days, including today. */
fun computeBalance(
    sessions: List<MirrorRow>,
    exercisesById: Map<String, MirrorRow>,
    today: CalendarDate,
    window: BalanceWindow,
    names: Comparator<String>,
): Balance {
    val totals = mutableMapOf<String, Double>()
    var unattributed = 0
    var sessionsCounted = 0
    val todayDay = dayNumber(today)
    for (row in sessions) {
        val date = row.completedSessionDate() ?: continue
        val offset = todayDay - dayNumber(date)
        if (offset < 0 || offset >= window.days) continue
        val entries = row.hardSetEntries() ?: continue
        sessionsCounted++
        for ((exerciseId, sets) in entries) {
            val count = sets.size
            if (count == 0) continue
            val weights = exerciseId?.let(exercisesById::get)?.data?.muscleWeights()
            if (weights.isNullOrEmpty()) {
                unattributed += count
            } else {
                for ((muscle, weight) in weights) {
                    totals[muscle] = (totals[muscle] ?: 0.0) + weight * count
                }
            }
        }
    }
    val weeks = window.days / 7.0
    return Balance(
        ranked =
            totals
                .map { (muscle, total) -> RankedMuscle(muscle, total / weeks) }
                .sortedWith(compareByDescending(RankedMuscle::setsPerWeek).thenBy(names, RankedMuscle::muscle)),
        notTrained = CANONICAL_MUSCLES.filterNot(totals::containsKey),
        unattributedSetsPerWeek = unattributed / weeks,
        sessionsCounted = sessionsCounted,
    )
}

internal fun MirrorRow.completedSessionDate(): CalendarDate? =
    lenient {
        if (deletedAt != null || data.requiredString("status") != "COMPLETED") return null
        parseIsoDate(data.requiredString("performedOn"))
    }

internal fun MirrorRow.hardSetEntries(): List<HardSetEntry>? =
    lenient {
        // Validate every nested entry and set before counting any part of the session.
        data.objects("exercises").map { entry ->
            val exerciseId = entry.string("exerciseId")
            val kind = entry.string("kind")
            val deleted = entry.string("deletedAt") != null
            val sets = entry.objects("sets").filter { it.isHardSet() }
            HardSetEntry(exerciseId, if (deleted || kind == "CARDIO") emptyList() else sets)
        }
    }

private fun JsonObject.isHardSet(): Boolean {
    val type = string("setType") ?: "WORKING"
    val completed = boolean("completed")
    val deleted = string("deletedAt") != null
    return !deleted && completed != false && type in COUNTED_TYPES
}

internal fun JsonObject.muscleWeights(): Map<String, Double>? =
    lenient {
        val secondary = strings("secondaryMuscles").orEmpty()
        val primary = strings("primaryMuscles").orEmpty()
        buildMap {
            for (name in secondary) put(jsTrim(name).lowercase(), 0.5)
            for (name in primary) put(jsTrim(name).lowercase(), 1.0)
            remove("")
        }
    }
