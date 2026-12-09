package com.reprise.core.session

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator

internal fun defaultPerSide(equipment: String?): Boolean = equipment == "dumbbell"

/*
 * Edits to a session in progress. Port of `web/src/features/session/edit.ts`. Nothing passed in is
 * changed; [mintId] is UUIDv7 in the app and a fixed sequence in tests.
 */

@Serializable
@JsonClassDiscriminator("kind")
sealed interface ExerciseChoice {
    @Serializable
    @SerialName("catalogue")
    data class Catalogue(
        val exerciseId: String,
        val name: String,
        val defaultKind: LoggingKind,
    ) : ExerciseChoice

    @Serializable
    @SerialName("custom")
    data class Custom(
        val customName: String,
    ) : ExerciseChoice
}

@Serializable
data class EditResult(
    val draft: Session,
    /** The exercise the screen should show next. */
    val current: String?,
)

/** What comes after logging a set: no rest, rest between sets, rest between units, or the end. */
@Serializable
enum class RestKind {
    @SerialName("none")
    NONE,

    @SerialName("sets")
    SETS,

    @SerialName("units")
    UNITS,

    @SerialName("done")
    DONE,
}

@Serializable
data class AfterLog(
    val current: String?,
    val rest: RestKind,
)

private fun SessionExercise.chosen(choice: ExerciseChoice): SessionExercise =
    when (choice) {
        is ExerciseChoice.Catalogue -> {
            copy(
                exerciseId = choice.exerciseId,
                customName = null,
                kind = choice.defaultKind,
                bodyweight = false,
            )
        }

        is ExerciseChoice.Custom -> {
            copy(
                exerciseId = null,
                customName = choice.customName,
                kind = LoggingKind.STRENGTH,
                bodyweight = false,
            )
        }
    }

fun renumberSets(sets: List<ExerciseSet>): List<ExerciseSet> =
    sets.mapIndexed { index, set -> set.copy(setIndex = index) }

private fun renumberExercises(exercises: List<SessionExercise>) =
    exercises.mapIndexed { index, exercise -> exercise.copy(orderIndex = index, sets = renumberSets(exercise.sets)) }

private fun ordered(session: Session) = session.exercises.sortedBy { it.orderIndex }

fun addExercise(
    draft: Session,
    choice: ExerciseChoice,
    mintId: () -> String,
): EditResult {
    val added =
        SessionExercise(
            id = mintId(),
            orderIndex = draft.exercises.size,
            kind = LoggingKind.STRENGTH,
            bodyweight = false,
        ).chosen(choice)
    return EditResult(draft.copy(exercises = renumberExercises(ordered(draft) + added)), added.id)
}

/** The first set not yet completed, or null when every set is. */
fun liveSetIndex(exercise: SessionExercise): Int? = exercise.sets.indexOfFirst { !it.completed }.takeIf { it >= 0 }

/** The first exercise with a set left to log, else the first exercise. */
fun firstCurrent(draft: Session): String? =
    ordered(draft).let { list ->
        (
            list.firstOrNull { liveSetIndex(it) != null }
                ?: list.firstOrNull()
        )?.id
    }

/**
 * Where logging a set of [exerciseId] goes next: the next member of its superset with no rest, the
 * next round of the unit after a set rest, the next unit after a unit rest, or done.
 */
fun afterLog(
    draft: Session,
    exerciseId: String,
): AfterLog {
    val blocks = groupAdjacent(draft.exercises)
    val blockIndex = blocks.indexOfFirst { block -> block.exercises.any { it.id == exerciseId } }
    val pending = { e: SessionExercise -> liveSetIndex(e) != null }
    if (draft.exercises.none(pending)) return AfterLog(null, RestKind.DONE)
    val block = blocks.getOrNull(blockIndex) ?: return AfterLog(firstCurrent(draft), RestKind.NONE)
    val memberIndex = block.exercises.indexOfFirst { it.id == exerciseId }
    block.exercises
        .drop(memberIndex + 1)
        .firstOrNull(pending)
        ?.let { return AfterLog(it.id, RestKind.NONE) }
    block.exercises.firstOrNull(pending)?.let { return AfterLog(it.id, RestKind.SETS) }
    val nextUnit = blocks.drop(blockIndex + 1).flatMap { it.exercises }.firstOrNull(pending)
    return if (nextUnit != null) AfterLog(nextUnit.id, RestKind.UNITS) else AfterLog(firstCurrent(draft), RestKind.SETS)
}

/** Moves the unit at [from] to [to]. Separate runs sharing a key stay distinct by taking their first member's id. */
fun moveBlock(
    exercises: List<SessionExercise>,
    from: Int,
    to: Int,
): List<SessionExercise> {
    val original = groupAdjacent(exercises)
    val keys = original.mapNotNull { it.supersetGroup }
    val blocks =
        if (keys.toSet().size == keys.size) {
            original
        } else {
            original.map { block ->
                if (block.supersetGroup == null) {
                    block
                } else {
                    block.copy(exercises = block.exercises.map { it.copy(supersetGroup = block.exercises[0].id) })
                }
            }
        }
    val moved = blocks.getOrNull(from)
    if (moved == null || to < 0 || to >= blocks.size) return exercises
    val without = blocks.filterIndexed { index, _ -> index != from }.toMutableList().apply { add(to, moved) }
    return clearDangling(renumberExercises(without.flatMap { it.exercises }))
}

fun removeSet(
    exercise: SessionExercise,
    setId: String,
): SessionExercise = exercise.copy(sets = renumberSets(exercise.sets.filter { it.id != setId }))

fun removeExercise(
    exercises: List<SessionExercise>,
    id: String,
): List<SessionExercise> = clearDangling(renumberExercises(exercises.sortedBy { it.orderIndex }.filter { it.id != id }))

/**
 * Replaces an exercise. With sets already logged, the logged part stays as the old exercise (out of
 * its superset) and the rest moves to a new entry with new ids: the server reconciles set ids per
 * exercise, and the old ids still name stored rows under the old entry.
 */
fun swapExercise(
    draft: Session,
    exerciseId: String,
    choice: ExerciseChoice,
    mintId: () -> String,
    equipment: String? = null,
): EditResult {
    val list = ordered(draft).toMutableList()
    val index = list.indexOfFirst { it.id == exerciseId }
    val old = list.getOrNull(index) ?: return EditResult(draft, firstCurrent(draft))
    val completed = old.sets.filter { it.completed }
    val split = completed.isNotEmpty()
    val id = if (split) mintId() else old.id
    val perSide = choice is ExerciseChoice.Catalogue && defaultPerSide(equipment)
    val sets =
        old.sets.filter { !it.completed }.map {
            it.copy(id = if (split) mintId() else it.id, weightKg = null, perSide = perSide)
        }
    val replacement =
        old.copy(id = id).chosen(choice).let {
            // Per-set reps belong to STRENGTH only; the server refuses them on HOLD or CARDIO.
            it.copy(
                note = null,
                targetSetReps =
                    if (it.kind ==
                        LoggingKind.STRENGTH
                    ) {
                        old.targetSetReps
                    } else {
                        null
                    },
                targetWeightKg = null,
                sets = renumberSets(sets),
            )
        }
    list[index] = replacement
    if (split) {
        val group = groupAdjacent(draft.exercises).first { block -> block.exercises.any { it.id == old.id } }
        val firstIndex = list.indexOfFirst { it.id == group.exercises[0].id }
        list.add(
            if (firstIndex <
                0
            ) {
                index
            } else {
                firstIndex
            },
            old.copy(supersetGroup = null, sets = renumberSets(completed)),
        )
    }
    return EditResult(draft.copy(exercises = renumberExercises(list)), replacement.id)
}

/** The server's cap on sets in one exercise. */
private const val MAX_SETS = 100

/** Warm-up sets ahead of the working sets; refused once a set is logged or warm-ups exist. */
fun addWarmups(
    exercise: SessionExercise,
    rungs: List<WarmupRung>,
    mintId: () -> String,
    equipment: String? = null,
): SessionExercise {
    if (exercise.sets.any { it.completed || it.setType == SetType.WARMUP } ||
        exercise.sets.size + rungs.size > MAX_SETS
    ) {
        return exercise
    }
    val perSide = exercise.sets.firstOrNull()?.perSide ?: defaultPerSide(equipment)
    val warmups =
        rungs.map {
            ExerciseSet(
                id = mintId(),
                setIndex = 0,
                setType = SetType.WARMUP,
                reps = it.reps,
                weightKg = it.weightKg,
                perSide = perSide,
                completed = false,
            )
        }
    return exercise.copy(sets = renumberSets(warmups + exercise.sets))
}

/**
 * The next set carries the last one's values forward, so nobody retypes them under a bar. Effort,
 * `completed`, the set type and the note never carry: they describe the set actually performed.
 */
fun nextSet(
    sets: List<ExerciseSet>,
    mintId: () -> String,
    equipment: String? = null,
): ExerciseSet {
    val last =
        sets.lastOrNull()
            ?: ExerciseSet(
                id = "",
                setIndex = 0,
                setType = SetType.WORKING,
                perSide = defaultPerSide(equipment),
                completed = false,
            )
    return last.copy(
        id = mintId(),
        setIndex = sets.size,
        rir = null,
        rpe = null,
        completed = false,
        setType = SetType.WORKING,
        note = null,
    )
}
