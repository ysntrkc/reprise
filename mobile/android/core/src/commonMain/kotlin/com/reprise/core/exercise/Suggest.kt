package com.reprise.core.exercise

/*
 * What to swap an exercise for: the same first primary muscle on other equipment. Port of
 * `web/src/features/session/suggest.ts`.
 */

private const val LIMIT = 3

private val GYM_EQUIPMENT = setOf("barbell", "dumbbell", "cable", "machine", "body only")

/**
 * Up to three: most shared muscles first, then the same force and mechanic, then common gym
 * equipment, then name. None for an exercise with no primary muscle, or a custom name ([current] null).
 */
fun swapSuggestions(
    current: CatalogueExercise?,
    catalogue: List<CatalogueExercise>,
    names: Comparator<String>,
): List<CatalogueExercise> {
    val firstMuscle = current?.primaryMuscles?.firstOrNull() ?: return emptyList()
    val muscles = (current.primaryMuscles + current.secondaryMuscles).toSet()

    fun shared(e: CatalogueExercise) = (e.primaryMuscles + e.secondaryMuscles).distinct().count { it in muscles }

    fun movement(e: CatalogueExercise) =
        (if (current.force != null && e.force == current.force) 1 else 0) +
            (if (current.mechanic != null && e.mechanic == current.mechanic) 1 else 0)

    fun common(e: CatalogueExercise) = if ((e.equipment ?: "") in GYM_EQUIPMENT) 1 else 0
    return catalogue
        .filter { it.id != current.id && it.equipment != current.equipment && firstMuscle in it.primaryMuscles }
        .sortedWith(
            compareByDescending<CatalogueExercise> { shared(it) }
                .thenByDescending { movement(it) }
                .thenByDescending { common(it) }
                .thenBy(names) { it.name },
        ).take(LIMIT)
}
