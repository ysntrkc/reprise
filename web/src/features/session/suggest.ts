import type { CatalogueExercise } from '../exercise/catalogue'

const LIMIT = 3

export function swapSuggestions(current: CatalogueExercise | null, catalogue: CatalogueExercise[]): CatalogueExercise[] {
  const firstMuscle = current?.primaryMuscles[0]
  if (current == null || firstMuscle == null) return []
  const muscles = new Set([...current.primaryMuscles, ...current.secondaryMuscles])
  const sharedMuscles = (exercise: CatalogueExercise) => [...new Set([...exercise.primaryMuscles, ...exercise.secondaryMuscles])]
    .filter((muscle) => muscles.has(muscle)).length
  const matchingMovement = (exercise: CatalogueExercise) => Number(current.force != null && exercise.force === current.force) + Number(current.mechanic != null && exercise.mechanic === current.mechanic)
  const gymEquipment = new Set(['barbell', 'dumbbell', 'cable', 'machine', 'body only'])
  const commonEquipment = (exercise: CatalogueExercise) => Number(gymEquipment.has(exercise.equipment ?? ''))
  return catalogue.filter((exercise) => exercise.id !== current.id && exercise.equipment !== current.equipment && exercise.primaryMuscles.includes(firstMuscle))
    .sort((a, b) => sharedMuscles(b) - sharedMuscles(a) || matchingMovement(b) - matchingMovement(a) || commonEquipment(b) - commonEquipment(a) || a.name.localeCompare(b.name))
    .slice(0, LIMIT)
}
