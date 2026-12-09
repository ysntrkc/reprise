@file:OptIn(ExperimentalSerializationApi::class)

package com.reprise.core.progression

import com.reprise.core.units.WeightUnit
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator

/*
 * Port of `web/src/features/progression/types.ts`. Serializable in the web's own shape (`code`,
 * `kind`, `type` and `tier` discriminators; optional fields left out, not null), so the shared cases
 * compare directly. Counts are whole numbers: the server stores reps, sets and seconds as smallint.
 */

@Serializable
enum class Rule { LINEAR, DOUBLE, TIME, PYRAMID, NONE }

@Serializable
sealed interface MissCause {
    @Serializable
    @SerialName("ZERO_SETS")
    data object ZeroSets : MissCause

    @Serializable
    @SerialName("UNCOMPLETED")
    data class Uncompleted(
        val setNumber: Int,
    ) : MissCause

    @Serializable
    @SerialName("SHORT_SETS")
    data class ShortSets(
        val completed: Int,
        val target: Int,
    ) : MissCause

    @Serializable
    @SerialName("REPS_BELOW")
    data class RepsBelow(
        val setNumber: Int,
        val reps: Int?,
        val target: Int,
    ) : MissCause

    @Serializable
    @SerialName("DURATION_BELOW")
    data class DurationBelow(
        val setNumber: Int,
        val seconds: Int?,
        val target: Int,
    ) : MissCause
}

@Serializable
@JsonClassDiscriminator("kind")
sealed interface Verdict {
    @Serializable
    @SerialName("HIT")
    data object Hit : Verdict

    @Serializable
    @SerialName("MISS")
    data class Miss(
        val cause: MissCause,
    ) : Verdict

    @Serializable
    @SerialName("UNJUDGED")
    data object Unjudged : Verdict
}

/** A rung named in the rack's own unit, when the rack is native. */
@Serializable
data class Rung(
    val value: Double,
    val unit: WeightUnit,
)

@Serializable
@JsonClassDiscriminator("tier")
sealed interface StepSource {
    @Serializable
    @SerialName("RACK")
    data class Rack(
        val placeName: String,
        @EncodeDefault(EncodeDefault.Mode.NEVER) val rung: Rung? = null,
    ) : StepSource

    @Serializable
    @SerialName("LEARNED")
    data class Learned(
        val sessions: Int,
    ) : StepSource

    @Serializable
    @SerialName("DEFAULT")
    data class Default(
        val equipment: String?,
        /** Pounds only: the 5 lb step a pound account gets for a barbell or dumbbell. */
        @EncodeDefault(EncodeDefault.Mode.NEVER) val unit: WeightUnit? = null,
    ) : StepSource
}

@Serializable
@JsonClassDiscriminator("code")
sealed interface Reason {
    /** The step the reason names, for the evidence line. */
    val stepSource: StepSource? get() = null

    @Serializable
    @SerialName("LINEAR_UP")
    data class LinearUp(
        val fromKg: Double,
        val toKg: Double,
        val reps: Int,
        val date: String,
        val source: StepSource,
    ) : Reason {
        override val stepSource get() = source
    }

    @Serializable
    @SerialName("PYRAMID_UP")
    data class PyramidUp(
        val fromKg: List<Double>,
        val toKg: List<Double>,
        val reps: List<Int>,
        val date: String,
        val source: StepSource,
    ) : Reason {
        override val stepSource get() = source
    }

    @Serializable
    @SerialName("DOUBLE_REPS_UP")
    data class DoubleRepsUp(
        val from: Int,
        val to: Int,
        val lo: Int,
        val hi: Int,
    ) : Reason

    @Serializable
    @SerialName("DOUBLE_WEIGHT_UP")
    data class DoubleWeightUp(
        val fromKg: Double,
        val toKg: Double,
        val lo: Int,
        val hi: Int,
        val source: StepSource,
    ) : Reason {
        override val stepSource get() = source
    }

    @Serializable
    @SerialName("TIME_UP")
    data class TimeUp(
        val fromSeconds: Int,
        val toSeconds: Int,
    ) : Reason

    @Serializable
    @SerialName("HOLD_MISS")
    data class HoldMiss(
        val cause: MissCause,
        val streak: Int,
        @EncodeDefault(EncodeDefault.Mode.NEVER) val atFloor: Boolean? = null,
    ) : Reason

    /** [from] and [to] are kilograms when [unit] is "kg", seconds when it is "s". */
    @Serializable
    @SerialName("DELOAD")
    data class Deload(
        val from: Double,
        val to: Double,
        val unit: String,
        val source: StepSource?,
    ) : Reason {
        override val stepSource get() = source
    }

    @Serializable
    @SerialName("PYRAMID_DELOAD")
    data class PyramidDeload(
        val fromKg: List<Double>,
        val toKg: List<Double>,
        val source: StepSource?,
    ) : Reason {
        override val stepSource get() = source
    }

    @Serializable
    @SerialName("TOP_OF_RACK")
    data class TopOfRack(
        val placeName: String,
    ) : Reason

    @Serializable
    @SerialName("TOP_OF_RANGE_BODYWEIGHT")
    data object TopOfRangeBodyweight : Reason

    @Serializable
    @SerialName("UNJUDGED")
    data object Unjudged : Reason

    @Serializable
    @SerialName("FIRST_TIME")
    data object FirstTime : Reason

    @Serializable
    @SerialName("MIXED_WEIGHTS")
    data object MixedWeights : Reason

    @Serializable
    @SerialName("NO_RULE")
    data object NoRule : Reason

    @Serializable
    @SerialName("REPEATED_EXERCISE")
    data object RepeatedExercise : Reason
}

/** A set that counts toward judging: not a warm-up, not a drop set. */
@Serializable
data class CountedSet(
    val reps: Int? = null,
    val weightKg: Double? = null,
    val durationSeconds: Int? = null,
    val completed: Boolean = false,
)

@Serializable
data class Evidence(
    val lastSessionDate: String,
    val countedSets: List<CountedSet>,
    val stepSource: StepSource?,
    val missStreak: Int,
)

@Serializable
data class Prescription(
    val rule: Rule,
    val weightKg: Double? = null,
    val setWeightsKg: List<Double>? = null,
    val reps: Int? = null,
    val durationSeconds: Int? = null,
    val reason: Reason,
    val evidence: Evidence? = null,
)
