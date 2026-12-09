import { useId, useState } from 'react'
import type { CatalogueExercise } from './catalogue'
import { rankExercises } from './filter'
import { useExerciseSearch } from './hooks/useExerciseSearch'
import { useExerciseUsage } from './hooks/useExerciseUsage'

/** Bound on `session_exercises.custom_name` and `routine_exercises.custom_name`, and on the
 *  server's `@Size(max = 160)`. */
export const MAX_CUSTOM_NAME = 160

/**
 * What the picker emits. A discriminated union rather than a nullable `exerciseId`, so a call site
 * that handles only one case fails to compile — the same tightening 5b applied to `ExerciseCard`'s
 * `name` prop. BR-01 (`exercise_id IS NOT NULL OR custom_name IS NOT NULL`) admits both shapes, and
 * both `session_exercises` and `routine_exercises` accept either.
 */
export type ExerciseChoice =
  | { kind: 'catalogue'; exerciseId: string; name: string; defaultKind: CatalogueExercise['defaultKind']; equipment?: string | null }
  | { kind: 'custom'; customName: string }

type ExercisePickerProps = {
  label: string
  onPick: (choice: ExerciseChoice) => void
}

type ResultsProps = {
  query: string
  results: CatalogueExercise[] | undefined
  onPick: (choice: ExerciseChoice) => void
}

/**
 * Three states, not two. `searchExercises` returns `[]` immediately for a blank query — "no
 * matches" must not appear before the user has typed anything — and `results` is `undefined`
 * while the IndexedDB read for a non-blank query has not resolved yet, which is a different state
 * than "resolved, and nothing matched". `RoutinesPage` already keeps `undefined` and `[]` apart;
 * this picker conflated them, the same shape as the bug `useExerciseSearch`'s own tests guard
 * against one layer down.
 */
function ExercisePickerResults({ query, results, onPick }: ResultsProps) {
  if (query.trim().length === 0) return null
  if (results === undefined) return <p className="mt-2 text-sm text-ink-dim">Searching…</p>
  if (results.length === 0) return <p className="mt-2 text-sm text-ink-dim">No exercises match.</p>

  return (
    <ul className="mt-2 flex flex-col gap-1">
      {results.map((exercise) => (
        <li key={exercise.id}>
          <button
            type="button"
            onClick={() => onPick({
              kind: 'catalogue', exerciseId: exercise.id, name: exercise.name, defaultKind: exercise.defaultKind,
              equipment: exercise.equipment,
            })}
            className="w-full rounded border p-2 text-left"
          >
            {exercise.name}
          </button>
        </li>
      ))}
    </ul>
  )
}

/**
 * Searches the mirrored catalogue by name, locally. Shared by the routine editor and the session
 * screen — the same act in both, and a second copy would be a second thing to fix.
 *
 * Owns its own query state rather than taking it as a prop: both callers wanted exactly this and
 * nothing else, and lifting it gave them a piece of state to hold for no reason.
 */
export default function ExercisePicker({ label, onPick }: ExercisePickerProps) {
  const [query, setQuery] = useState('')
  const { sessions } = useExerciseUsage()
  const found = useExerciseSearch(query)
  const results = found && rankExercises(found, query, sessions)
  const inputId = useId()

  const pick = (choice: ExerciseChoice) => {
    onPick(choice)
    // Adding a second exercise starts from an empty box, not from the last search.
    setQuery('')
  }

  const trimmed = query.trim()
  // Offered whenever non-blank text within the length bound is typed — alongside any catalogue
  // matches, not only in their absence. A user may want a free-text name even when the catalogue
  // has near-matches, and this is the offline answer to an uncatalogued exercise: no catalogue
  // row, no network.
  const canAddByName = trimmed.length > 0 && trimmed.length <= MAX_CUSTOM_NAME

  return (
    <div>
      <label htmlFor={inputId} className="mb-1 block font-medium">{label}</label>
      <input
        id={inputId}
        value={query}
        onChange={(event) => setQuery(event.target.value)}
        placeholder="Search exercises"
        className="w-full rounded border p-2"
      />
      <ExercisePickerResults query={query} results={results} onPick={pick} />
      {canAddByName && (
        <button
          type="button"
          onClick={() => pick({ kind: 'custom', customName: trimmed })}
          className="mt-2 w-full rounded border border-dashed p-2 text-left"
        >
          {`Add "${trimmed}" by name`}
        </button>
      )}
    </div>
  )
}
