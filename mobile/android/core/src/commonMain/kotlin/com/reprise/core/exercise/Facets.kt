package com.reprise.core.exercise

import kotlinx.serialization.Serializable

@Serializable
data class Facets(
    val equipment: List<String>,
    val muscles: List<String>,
    val categories: List<String>,
    val levels: List<String>,
)

/** All mirrored rows supply options; filtering the rows must never narrow the options. */
fun deriveFacets(
    exercises: List<CatalogueExercise>,
    names: Comparator<String>,
): Facets {
    fun sorted(values: List<String?>) = values.filterNotNull().distinct().sortedWith(names)
    return Facets(
        equipment = sorted(exercises.map { it.equipment }),
        muscles = sorted(exercises.flatMap { it.primaryMuscles }),
        categories = sorted(exercises.map { it.category }),
        levels = sorted(exercises.map { it.level }),
    )
}
