import type { components } from '../api/types.js'
import { block, labelled, list, pageText, parts } from './text.js'

type Schemas = components['schemas']

export function formatExercisePage(response: Schemas['CursorPageExerciseResponse']): string {
  const lines = (response.items ?? []).map((e) =>
    parts([
      `${e.name ?? 'Unnamed exercise'} (id ${e.id ?? 'unknown'})`,
      labelled('equipment', e.equipment),
      labelled('category', e.category),
      labelled('level', e.level),
      labelled('kind', e.defaultKind),
      labelled('primary', list(e.primaryMuscles)),
      labelled('secondary', list(e.secondaryMuscles)),
      labelled('source', e.source),
    ]),
  )
  return pageText(lines, 'No exercises found.', response.nextCursor, response.hasMore)
}

export function formatExercise(e: Schemas['ExerciseDetailResponse']): string {
  const steps = (e.instructions ?? []).map((s, i) => `  ${i + 1}. ${s}`)
  return block([
    `${e.name ?? 'Unnamed exercise'} (id ${e.id ?? 'unknown'})`,
    labelled('Equipment', e.equipment),
    labelled('Category', e.category),
    labelled('Kind', e.defaultKind),
    labelled('Level', e.level),
    labelled('Force', e.force),
    labelled('Mechanic', e.mechanic),
    labelled('Primary muscles', list(e.primaryMuscles)),
    labelled('Secondary muscles', list(e.secondaryMuscles)),
    labelled('Source', e.source),
    labelled('License', parts([e.licenseCode, e.licenseAuthor], ', ')),
    labelled('Source URL', e.sourceUrl),
    steps.length > 0 ? 'Instructions:' : undefined,
    ...steps,
  ])
}
