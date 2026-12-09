package com.reprise.core.progression

import com.reprise.core.MirrorRow
import com.reprise.core.boolean
import com.reprise.core.int
import com.reprise.core.lenient
import com.reprise.core.number
import com.reprise.core.objects
import com.reprise.core.requiredObjects
import com.reprise.core.requiredString
import com.reprise.core.session.splitTargetReps
import com.reprise.core.string
import com.reprise.core.strings
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * An exercise's completed history, newest first. Port of `web/src/features/progression/history.ts`.
 */

@Serializable
data class HistoryEntry(
    val sessionId: String = "",
    val performedOn: String = "",
    val targetSets: Int? = null,
    val targetReps: Int? = null,
    val targetSetReps: List<Int>? = null,
    val targetDurationSeconds: Int? = null,
    val perSide: Boolean = false,
    val bodyweight: Boolean = false,
    val countedSets: List<CountedSet> = emptyList(),
)

@Serializable
data class History(
    val entries: List<HistoryEntry>,
    /** The newest session logged the exercise more than once: no single base to progress from. */
    val repeated: Boolean,
)

private val ISO_DATE = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$")

/** A real calendar day in `YYYY-MM-DD`, as the web checks it by round-tripping through `Date`. */
internal fun isCalendarDate(value: String): Boolean {
    val (year, month, day) =
        ISO_DATE
            .find(value)
            ?.destructured
            ?.toList()
            ?.map(String::toInt) ?: return false
    if (month !in 1..12) return false
    val leap = year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)
    val days = intArrayOf(31, if (leap) 29 else 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)[month - 1]
    return day in 1..days
}

private class ReadSet(
    val setType: String?,
    val counted: CountedSet,
    val perSide: Boolean?,
)

private class ReadEntry(
    val exerciseId: String?,
    val targetSets: Int?,
    val targetReps: Int?,
    val targetDurationSeconds: Int?,
    val bodyweight: Boolean?,
    val targetSetReps: List<String>?,
    val sets: List<ReadSet>,
)

private class ReadSession(
    val status: String,
    val routineId: String?,
    val performedOn: String,
    val exercises: List<ReadEntry>,
)

private fun readSet(set: JsonObject) =
    ReadSet(
        set.string("setType"),
        CountedSet(
            set.int("reps"),
            set.number("weightKg"),
            set.int("durationSeconds"),
            set.boolean("completed") == true,
        ),
        set.boolean("perSide"),
    )

private fun readEntry(entry: JsonObject) =
    ReadEntry(
        entry.string("exerciseId"),
        entry.int("targetSets"),
        entry.int("targetReps"),
        entry.int("targetDurationSeconds"),
        entry.boolean("bodyweight"),
        entry.strings("targetSetReps"),
        entry.objects("sets").map(::readSet),
    )

private fun readSession(data: JsonObject): ReadSession? =
    lenient {
        val performedOn = data.requiredString("performedOn")
        if (!isCalendarDate(performedOn)) return@lenient null
        ReadSession(
            data.requiredString("status"),
            data.string("routineId"),
            performedOn,
            data.requiredObjects("exercises").map(::readEntry),
        )
    }

private class Candidate(
    val row: MirrorRow,
    val session: ReadSession,
    val matches: List<ReadEntry>,
)

private fun historyEntry(
    row: MirrorRow,
    session: ReadSession,
    entry: ReadEntry,
): HistoryEntry {
    val counted = entry.sets.filter { it.setType != "WARMUP" && it.setType != "DROP" }
    val setReps = entry.targetSetReps?.map { splitTargetReps(it).reps }
    return HistoryEntry(
        sessionId = row.id,
        performedOn = session.performedOn,
        targetSets = entry.targetSets,
        targetReps = entry.targetReps,
        targetSetReps = setReps?.takeIf { reps -> reps.all { it != null } }?.map { it!! },
        targetDurationSeconds = entry.targetDurationSeconds,
        perSide = counted.any { it.perSide == true },
        bodyweight = entry.bodyweight == true,
        countedSets = counted.map { it.counted },
    )
}

/**
 * Completed sessions that logged [exerciseId], newest first (date, then id). Sessions of [routineId]
 * win when there are any; otherwise every session of the exercise counts.
 */
fun historyFor(
    sessions: List<MirrorRow>,
    routineId: String,
    exerciseId: String,
): History {
    val candidates =
        sessions
            .mapNotNull { row ->
                val session = readSession(row.data)?.takeIf { it.status == "COMPLETED" } ?: return@mapNotNull null
                val matches = session.exercises.filter { it.exerciseId == exerciseId }
                if (matches.isEmpty()) null else Candidate(row, session, matches)
            }.sortedWith(compareByDescending<Candidate> { it.session.performedOn }.thenByDescending { it.row.id })
    val routine = candidates.filter { it.session.routineId == routineId }
    val selected = routine.ifEmpty { candidates }
    return History(
        entries = selected.flatMap { c -> c.matches.map { historyEntry(c.row, c.session, it) } },
        repeated = (selected.firstOrNull()?.matches?.size ?: 0) > 1,
    )
}

@Serializable
@JsonClassDiscriminator("kind")
sealed interface BaseWeight {
    @Serializable
    @SerialName("BASE")
    data class Base(
        val weightKg: Double,
        val from: HistoryEntry,
    ) : BaseWeight

    @Serializable
    @SerialName("MIXED")
    data object Mixed : BaseWeight

    @Serializable
    @SerialName("NONE")
    data object None : BaseWeight
}

/** The one weight every counted set of the newest entry with sets used, or why there is none. */
fun baseWeight(entries: List<HistoryEntry>): BaseWeight {
    val from = entries.firstOrNull { it.countedSets.isNotEmpty() } ?: return BaseWeight.None
    val weights = from.countedSets.map { it.weightKg ?: if (from.bodyweight) 0.0 else null }
    if (weights.any { it == null || (!from.bodyweight && it <= 0) }) return BaseWeight.None
    if (weights.any { it != weights[0] }) return BaseWeight.Mixed
    return BaseWeight.Base(weights[0]!!, from)
}

/** Misses in a row at [baseKg] (seconds for TIME), newest first, stopping at a hit or another base. */
fun missStreak(
    rule: Rule,
    entries: List<HistoryEntry>,
    baseKg: Double,
): Int {
    var misses = 0
    for (entry in entries) {
        val values: List<Double?> =
            if (rule == Rule.TIME) {
                entry.targetDurationSeconds?.let { listOf(it.toDouble()) }
                    ?: entry.countedSets.map { it.durationSeconds?.toDouble() }
            } else {
                entry.countedSets.map { it.weightKg }
            }
        // A zero-set miss has no own weight, so it belongs to the last established base.
        if (values.isNotEmpty() && values.any { it != null && it != baseKg }) break
        when (judge(rule, entry)) {
            Verdict.Hit -> break
            is Verdict.Miss -> misses += 1
            Verdict.Unjudged -> Unit
        }
    }
    return misses
}

fun pyramidMissStreak(
    entries: List<HistoryEntry>,
    baseWeightsKg: List<Double>,
): Int {
    var misses = 0
    for (entry in entries) {
        val weights = entry.countedSets.take(baseWeightsKg.size).map { it.weightKg }
        val other =
            weights.size != baseWeightsKg.size ||
                weights.indices.any { weights[it] == null || weights[it] != baseWeightsKg[it] }
        if (weights.isNotEmpty() && other) break
        when (judgePyramid(entry)) {
            Verdict.Hit -> break
            is Verdict.Miss -> misses += 1
            Verdict.Unjudged -> Unit
        }
    }
    return misses
}

/** Rows strictly before ([performedOn], [id]); a null [id] keeps nothing from that day. */
fun sessionsBefore(
    sessions: List<MirrorRow>,
    performedOn: String,
    id: String?,
): List<MirrorRow> =
    sessions.filter { row ->
        val date = (row.data["performedOn"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: ""
        date < performedOn || (date == performedOn && (id == null || row.id < id))
    }
