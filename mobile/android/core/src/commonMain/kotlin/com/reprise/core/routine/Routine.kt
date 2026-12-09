package com.reprise.core.routine

import com.reprise.core.session.Groupable
import com.reprise.core.session.LoggingKind

/** The authored draft only: pulled ids, versions and provenance never become push fields. */
data class RoutineDraft(
    val name: String,
    val description: String? = null,
    val placeId: String? = null,
    val archived: Boolean? = null,
    val exercises: List<RoutineEntry> = emptyList(),
)

/** Numbers stay numeric while editing; sanitizeExercise drops invalid or fractional integer inputs. */
data class RoutineEntry(
    val id: String,
    val exerciseId: String? = null,
    val customName: String? = null,
    override val orderIndex: Int,
    val kind: LoggingKind? = null,
    /** Absence lets the server seed from the catalogue; false explicitly suppresses that seed. */
    val bodyweight: Boolean? = null,
    override val supersetGroup: String? = null,
    val targetSets: Double? = null,
    val targetReps: String? = null,
    val targetSetReps: List<String>? = null,
    val targetDurationSeconds: Double? = null,
    val targetRestSeconds: Double? = null,
    val targetWeightKg: Double? = null,
    val targetSetWeightsKg: List<Double?>? = null,
    val note: String? = null,
    /** The read preserves explicit nulls as well as omissions, including on untouched pulled entries. */
    internal val nullFields: Set<String> = emptySet(),
) : Groupable<RoutineEntry> {
    override fun withSupersetGroup(group: String?): RoutineEntry =
        copy(
            supersetGroup = group,
            nullFields =
                if (group ==
                    null
                ) {
                    nullFields + "supersetGroup"
                } else {
                    nullFields - "supersetGroup"
                },
        )
}
