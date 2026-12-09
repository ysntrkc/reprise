import type { CatalogueExercise } from './catalogue'

export type Facets = {
  equipment: string[]
  muscles: string[]
  categories: string[]
  levels: string[]
}

function uniqueSorted(values: (string | null)[]): string[] {
  return [...new Set(values.filter((value): value is string => value !== null))].sort((a, b) =>
    a.localeCompare(b),
  )
}

/**
 * The facet lists, derived from the rows this device actually holds.
 *
 * Deliberately not `GET /exercises/filters`. The library filters the mirror, so the options must
 * describe the mirror: a server-supplied list rendered offline would offer equipment and muscle
 * values matching zero local rows, and a filter that always returns nothing is worse than an absent
 * one. That route therefore has no caller in this client — see the spec's carried items, so it is
 * not mistaken for dead code.
 *
 * Derived from *all* parsed rows, never from the filtered result: narrowing the options as the user
 * selects would empty the other facets and make a chosen filter impossible to widen again.
 */
export function deriveFacets(exercises: CatalogueExercise[]): Facets {
  return {
    equipment: uniqueSorted(exercises.map((exercise) => exercise.equipment)),
    // Primary muscles only, matching `filterExercises`. A facet the filter cannot act on is a
    // dead option.
    muscles: uniqueSorted(exercises.flatMap((exercise) => exercise.primaryMuscles)),
    categories: uniqueSorted(exercises.map((exercise) => exercise.category)),
    levels: uniqueSorted(exercises.map((exercise) => exercise.level)),
  }
}
