/**
 * The catalogue's muscle vocabulary: free-exercise-db's lowercase names, into which wger muscles
 * are mapped (`WgerMapping.muscles`). `ExerciseFiltersIT.MUSCLES` pins the same seventeen on the
 * server. "Not trained" is judged against this fixed list rather than the names the mirrored
 * catalogue happens to hold, so a catalogue update never changes a user's zero list.
 */
export const CANONICAL_MUSCLES: readonly string[] = [
  'abdominals', 'abductors', 'adductors', 'biceps', 'calves', 'chest', 'forearms', 'glutes',
  'hamstrings', 'lats', 'lower back', 'middle back', 'neck', 'quadriceps', 'shoulders', 'traps',
  'triceps',
]

/** "middle back" → "Middle back"; any name, canonical or not. */
export function muscleLabel(name: string): string {
  return name.charAt(0).toUpperCase() + name.slice(1)
}
