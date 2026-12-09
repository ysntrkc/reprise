package com.reprise.core.session

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The server's three entry kinds; port of `web/src/features/session/types.ts`. */
@Serializable
enum class LoggingKind { STRENGTH, CARDIO, HOLD }

@Serializable
enum class SetType { WARMUP, WORKING, DROP, FAILURE }

@Serializable
enum class SessionStatus { DRAFT, COMPLETED }

/**
 * One logged set. Every measurement is nullable because the kinds use disjoint subsets: STRENGTH
 * has reps and weight, CARDIO duration, distance and rpm, HOLD duration alone.
 */
@Serializable
data class ExerciseSet(
    val id: String,
    val setIndex: Int,
    val setType: SetType,
    val reps: Int? = null,
    /** A rep count that is not a number ("8/leg", "AMRAP"). Never both this and [reps]. */
    val repsLabel: String? = null,
    val weightKg: Double? = null,
    val perSide: Boolean,
    val durationSeconds: Int? = null,
    val distanceKm: Double? = null,
    val rpm: Int? = null,
    /** 0–10; 0 is a set taken to failure. */
    val rir: Double? = null,
    /** 6–10; "not rated" is null, never 0. Never set alongside [rir]. */
    val rpe: Double? = null,
    val restSeconds: Int? = null,
    val completed: Boolean,
    val note: String? = null,
)

/** One exercise in a session, with the prescription frozen when the session was composed. */
@Serializable
data class SessionExercise(
    val id: String,
    val exerciseId: String? = null,
    val customName: String? = null,
    override val orderIndex: Int,
    val kind: LoggingKind,
    /** When true, a set's weight is the load added to bodyweight. */
    val bodyweight: Boolean,
    /** Adjacent entries sharing a value form one superset. */
    override val supersetGroup: String? = null,
    val targetSets: Int? = null,
    val targetReps: Int? = null,
    val targetSetReps: List<String>? = null,
    val targetWeightKg: Double? = null,
    val targetDurationSeconds: Int? = null,
    val targetRestSeconds: Int? = null,
    val note: String? = null,
    val sets: List<ExerciseSet> = emptyList(),
) : Groupable<SessionExercise> {
    override fun withSupersetGroup(group: String?): SessionExercise = copy(supersetGroup = group)
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class Session(
    val performedOn: String,
    val placeId: String? = null,
    val status: SessionStatus,
    val startedAt: String? = null,
    val completedAt: String? = null,
    /**
     * When this device reopened the session, kept until a push is judged; the server measures the
     * 48-hour window against it. Written only when set, as the web does: a pulled row never has it.
     */
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val reopenedAt: String? = null,
    val durationSeconds: Int? = null,
    val perceivedEffort: Int? = null,
    val note: String? = null,
    /** Which routine this was composed from. Write-once on the server. */
    val routineId: String? = null,
    val exercises: List<SessionExercise> = emptyList(),
)

/**
 * Reads and writes the session document. Writing spells every null out, as the PWA's push payload
 * does; reading is the mirror's lenient parse (see [parseMirroredSession]).
 */
val sessionJson =
    Json {
        encodeDefaults = true
        explicitNulls = true
    }
