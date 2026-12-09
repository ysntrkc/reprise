package com.reprise.core.session

import com.reprise.core.MirrorRow
import com.reprise.core.progression.Prescription
import com.reprise.core.progression.PrescriptionContext
import com.reprise.core.progression.Rule
import com.reprise.core.progression.prescribe
import com.reprise.core.progression.sessionsBefore
import com.reprise.core.units.WeightUnit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/*
 * A draft session composed from a routine and the user's own history, entirely on the device: the
 * server's from-routine route cannot be reached offline. Port of `web/src/features/session/compose.ts`
 * and `start.ts`; `SessionFromRoutineDrafter` must produce the same draft for the same inputs.
 */

@Serializable
data class RepsTarget(
    val reps: Int?,
    val label: String?,
)

private val COUNT = Regex("^\\+?\\d+$")

/**
 * `"10"` is a count; `"8-12"` and `"AMRAP"` are labels, never a coerced 8. As strict as the server's
 * `Short.parseShort`: `" 10"`, `"10.0"` and `"1e3"` are labels, and a count above 32767 (smallint) too.
 */
fun splitTargetReps(target: String?): RepsTarget {
    if (target == null) return RepsTarget(null, null)
    val count =
        if (COUNT.matches(
                target,
            )
        ) {
            target
                .removePrefix("+")
                .trimStart('0')
                .ifEmpty { "0" }
                .toIntOrNull()
        } else {
            null
        }
    return if (count != null && count in 1..32767) RepsTarget(count, null) else RepsTarget(null, target)
}

/** The server's `MAX_SETS_PER_EXERCISE`: a legacy routine's count is clamped to it when composed. */
private const val MAX_SETS_PER_EXERCISE = 100

private fun kindOf(entry: JsonObject): LoggingKind =
    // shortcut: an unknown kind composes as STRENGTH where the web keeps the raw string; the server sends three.
    entry.asString("kind")?.let { k -> LoggingKind.entries.firstOrNull { it.name == k } } ?: LoggingKind.STRENGTH

private fun JsonObject.listItem(
    key: String,
    index: Int,
): JsonElement? = (this[key] as? JsonArray)?.getOrNull(index)

private fun present(
    entry: JsonObject,
    key: String,
) = (entry[key] ?: JsonNull) !is JsonNull

private fun repsForSet(
    entry: JsonObject,
    index: Int,
): String? {
    val value = if (present(entry, "targetSetReps")) entry.listItem("targetSetReps", index) else entry["targetReps"]
    return (value as? JsonPrimitive)?.takeIf { it.isString }?.content
}

private fun startingWeightForSet(
    entry: JsonObject,
    index: Int,
): Double? {
    val value =
        if (present(
                entry,
                "targetSetWeightsKg",
            )
        ) {
            entry.listItem("targetSetWeightsKg", index)
        } else {
            entry["targetWeightKg"]
        }
    return (value as? JsonPrimitive)?.takeUnless { it.isString || it is JsonNull }?.content?.toDoubleOrNull()
}

/**
 * The scalar weight a session entry freezes: the prescription's, else the routine's starting weight
 * for a strength entry with no history. Shared with the drift check, which judges against what
 * composition wrote.
 */
fun frozenTargetWeightKg(
    prescription: Prescription?,
    entry: JsonObject,
    hasHistory: Boolean,
): Double? {
    val prescribed = prescription?.takeIf { it.rule != Rule.NONE }
    if (prescribed?.rule == Rule.PYRAMID) return null
    val starting = kindOf(entry) == LoggingKind.STRENGTH && !hasHistory
    return prescribed?.weightKg ?: if (starting) entry.asNumber("targetWeightKg") else null
}

private class SetTargets(
    val reps: RepsTarget,
    val restSeconds: Int?,
    val weightKg: Double?,
    val startingWeightKg: Double?,
    val durationSeconds: Int?,
    val perSide: Boolean,
)

private fun composeSet(
    id: String,
    setIndex: Int,
    eligible: List<EligibleSet>,
    targets: SetTargets,
): ExerciseSet {
    // Past the end of the history the surplus repeats the LAST eligible set.
    val source = eligible.getOrNull(setIndex) ?: eligible.lastOrNull()
    val targetsReps = targets.reps.reps != null || targets.reps.label != null
    return ExerciseSet(
        id = id,
        setIndex = setIndex,
        setType = SetType.WORKING,
        // The routine's target wins wherever it states one; history never supplies a label.
        reps = if (targetsReps) targets.reps.reps else source?.reps,
        repsLabel = if (targetsReps) targets.reps.label else null,
        weightKg = targets.weightKg ?: source?.weightKg ?: targets.startingWeightKg,
        perSide = source?.perSide ?: targets.perSide,
        durationSeconds = targets.durationSeconds,
        restSeconds = targets.restSeconds ?: source?.restSeconds,
        completed = false,
    )
}

private fun composeExercise(
    entry: JsonObject,
    orderIndex: Int,
    lastValues: Map<String, List<EligibleSet>>,
    prescriptions: Map<String, Prescription>?,
    mintId: () -> String,
    exercises: List<MirrorRow>,
): SessionExercise {
    val exerciseId = entry.asString("exerciseId")
    val key = exerciseId?.takeIf { it.isNotEmpty() }
    val recommendation = key?.let { prescriptions?.get(it) }
    val prescribed = recommendation?.takeIf { it.rule != Rule.NONE }
    val eligible = key?.let { lastValues[it] }.orEmpty()
    val equipment = key?.let { id -> exercises.firstOrNull { it.id == id }?.data?.asString("equipment") }
    val perSide = defaultPerSide(equipment)
    val targetSets = entry.asInt("targetSets")
    val restSeconds = entry.asInt("targetRestSeconds")
    val kind = kindOf(entry)
    // Prescription, then last values, then the routine's starting weight, then none.
    val starting = kind == LoggingKind.STRENGTH && eligible.isEmpty()
    // The routine's own count, else what was done last time, else one set to log into.
    val setCount = targetSets?.coerceIn(0, MAX_SETS_PER_EXERCISE) ?: eligible.size.coerceAtLeast(1)
    val id = mintId()
    return SessionExercise(
        id = id,
        exerciseId = exerciseId,
        customName = entry.asString("customName"),
        orderIndex = orderIndex,
        kind = kind,
        bodyweight = entry.isTrue("bodyweight"),
        supersetGroup = entry.asString("supersetGroup"),
        targetSets = targetSets,
        targetReps = prescribed?.reps ?: splitTargetReps(entry.asString("targetReps")).reps,
        targetSetReps = (entry["targetSetReps"] as? JsonArray)?.map { (it as JsonPrimitive).content },
        targetWeightKg = frozenTargetWeightKg(recommendation, entry, eligible.isNotEmpty()),
        targetDurationSeconds = prescribed?.durationSeconds ?: entry.asInt("targetDurationSeconds"),
        targetRestSeconds = restSeconds,
        // The routine's cue, copied so the session can edit it without touching the routine.
        note = entry.asString("note"),
        sets =
            (0 until setCount).map { setIndex ->
                val reps =
                    prescribed?.reps?.let { RepsTarget(it, null) } ?: splitTargetReps(repsForSet(entry, setIndex))
                val targets =
                    SetTargets(
                        reps = reps,
                        restSeconds = restSeconds,
                        weightKg = prescribed?.setWeightsKg?.getOrNull(setIndex) ?: prescribed?.weightKg,
                        startingWeightKg = if (starting) startingWeightForSet(entry, setIndex) else null,
                        durationSeconds = prescribed?.durationSeconds,
                        perSide = perSide,
                    )
                composeSet(mintId(), setIndex, eligible, targets)
            },
    )
}

/**
 * A DRAFT session from [routine]: a session composed from a template records something that has not
 * happened yet. [lastValues] is keyed by exercise id ([lastValuesByExercise]); [mintId] is UUIDv7 in
 * the app and a fixed sequence in tests.
 */
fun composeFromRoutine(
    routine: MirrorRow,
    lastValues: Map<String, List<EligibleSet>>,
    performedOn: String,
    mintId: () -> String,
    placeId: String? = null,
    note: String? = null,
    prescriptions: Map<String, Prescription>? = null,
    exercises: List<MirrorRow> = emptyList(),
): Session =
    Session(
        performedOn = performedOn,
        placeId = placeId ?: routine.data.asString("placeId"),
        status = SessionStatus.DRAFT,
        note = note,
        routineId = routine.id,
        exercises =
            routine.data
                .objectList("exercises")
                .sortedBy { it.asNumber("orderIndex") ?: 0.0 }
                .mapIndexed { index, entry ->
                    composeExercise(entry, index, lastValues, prescriptions, mintId, exercises)
                },
    )

/** The mirrored rows composition reads, and the account unit progression's default step uses. */
data class StartMirrors(
    val sessions: List<MirrorRow>,
    val places: List<MirrorRow>,
    val exercises: List<MirrorRow>,
    val unit: WeightUnit,
)

fun effectivePlaceId(
    optionPlaceId: String?,
    routinePlaceId: JsonElement?,
): String? = optionPlaceId ?: (routinePlaceId as? JsonPrimitive)?.takeIf { it.isString }?.content

fun startDay(
    stamp: String,
    offsetMinutes: Int,
): String = (Instant.parse(stamp) + offsetMinutes.minutes).toString().take(10)

/**
 * Progression for each routine entry with an exercise id, using history through [performedOn]
 * at the effective place. The start sheet's reason line reads these; [previewFrom] applies them.
 */
fun prescriptionsFor(
    routine: MirrorRow,
    optionPlaceId: String?,
    performedOn: String,
    mirrors: StartMirrors,
): Map<String, Prescription> {
    val entries = routine.data.objectList("exercises")
    // The draft's id is minted later and is newer than every row, so a null id includes same-day rows.
    val context =
        PrescriptionContext(
            routine.id,
            entries,
            effectivePlaceId(optionPlaceId, routine.data["placeId"]),
            sessionsBefore(mirrors.sessions, performedOn, null),
            mirrors.places,
            mirrors.exercises,
            mirrors.unit,
        )
    return entries.mapNotNull { e -> e.asString("exerciseId")?.let { it to prescribe(e, context) } }.toMap()
}

/** The unsaved preview and Start share this: history, then progression, then composition. */
fun previewFrom(
    routine: MirrorRow,
    optionPlaceId: String?,
    performedOn: String,
    mirrors: StartMirrors,
    mintId: () -> String,
): Session {
    val exerciseIds = routine.data.objectList("exercises").mapNotNull { it.asString("exerciseId") }
    return composeFromRoutine(
        routine,
        lastValuesByExercise(mirrors.sessions, exerciseIds),
        performedOn,
        mintId,
        effectivePlaceId(optionPlaceId, routine.data["placeId"]),
        null,
        prescriptionsFor(routine, optionPlaceId, performedOn, mirrors),
        mirrors.exercises,
    )
}
