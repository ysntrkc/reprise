import { useState, type ReactNode, type RefObject } from 'react'
import type { CatalogueExercise } from '../../features/exercise/catalogue'
import { MAX_CUSTOM_NAME, type ExerciseChoice } from '../../features/exercise/ExercisePicker'
import { EMPTY_CRITERIA, rankExercises } from '../../features/exercise/filter'
import { useExerciseLibrary } from '../../features/exercise/hooks/useExerciseLibrary'
import { useExerciseSearch } from '../../features/exercise/hooks/useExerciseSearch'
import { useExerciseUsage, type ExerciseUsage } from '../../features/exercise/hooks/useExerciseUsage'
import { formatDayMonth } from '../../features/stats/dates'
import { swapSuggestions } from '../../features/session/suggest'
import type { SessionExerciseDraft } from '../../features/session/types'
import BottomSheet from '../ui/BottomSheet'
import Button from '../ui/Button'
import { TOUCH_MIN_CLASS } from '../ui/touch'

type ExercisePickerSheetProps = {
  returnFocus: RefObject<HTMLButtonElement | null>
  onPick: (choice: ExerciseChoice) => void
  onClose: () => void
} & ({ mode: 'add' } | { mode: 'swap'; exercise: SessionExerciseDraft; exerciseName: string })

const RECENT_COUNT = 10

const EQUIPMENT = [
  { label: 'All', value: null }, { label: 'Barbell', value: 'barbell' },
  { label: 'Dumbbell', value: 'dumbbell' }, { label: 'Cable', value: 'cable' },
  { label: 'Machine', value: 'machine' }, { label: 'Body only', value: 'body only' },
]

/** Its own component so the whole-catalogue read happens only where Recent can show (add mode, blank search). */
function RecentExercises({ usage, rows }: {
  usage: ExerciseUsage
  rows: (exercises: CatalogueExercise[], trailing: (exercise: CatalogueExercise) => ReactNode) => ReactNode
}) {
  const library = useExerciseLibrary(EMPTY_CRITERIA)
  const recent = library === undefined ? [] : usage.ids.slice(0, RECENT_COUNT)
    .map((id) => library.all.find((exercise) => exercise.id === id)).filter((exercise) => exercise !== undefined)
  if (recent.length === 0) return null
  // performedOn is a plain calendar date; read as UTC midnight and formatted in UTC so no timezone shifts it.
  const lastDone = (exercise: CatalogueExercise) => {
    const day = usage.lastDone.get(exercise.id)
    return day == null ? null : <><span className="sr-only">last done </span>{formatDayMonth(day)}</>
  }
  return <section aria-label="Recent" className="mb-4">
    <h3 className="text-xs uppercase tracking-widest text-ink-dim">Recent</h3>
    {rows(recent, lastDone)}
  </section>
}

export default function ExercisePickerSheet(props: ExercisePickerSheetProps) {
  const [query, setQuery] = useState('')
  const [equipment, setEquipment] = useState<string | null>(null)
  const results = useExerciseSearch(query, equipment)
  const usage = useExerciseUsage()
  const swap = props.mode === 'swap'
  const title = swap ? `Swap ${props.exerciseName}` : 'Add exercise'
  const trimmed = query.trim()
  const currentId = swap ? props.exercise.exerciseId : null
  const firstMuscle = swap && trimmed.length === 0 && equipment == null ? results?.find((exercise) => exercise.id === currentId)?.primaryMuscles[0] : undefined
  const suggestions = swap && trimmed.length === 0 && equipment == null
    ? swapSuggestions(results?.find((exercise) => exercise.id === currentId) ?? null, results ?? []) : []
  const suggestionIds = new Set(suggestions.map((exercise) => exercise.id))
  const prompt = !swap && trimmed.length === 0 && equipment == null
  const ranked = results && rankExercises(results, query, usage.sessions)
  const matches = ranked?.filter((exercise) => exercise.id !== currentId && (firstMuscle == null || exercise.primaryMuscles.includes(firstMuscle)))
  const all = matches?.filter((exercise) => !suggestionIds.has(exercise.id))
  const capped = trimmed.length === 0 && (matches?.length ?? 0) > 50
  const shown = capped ? all?.slice(0, 50 - suggestions.length) : all

  const pick = (choice: ExerciseChoice) => { props.onPick(choice); props.onClose() }
  const rows = (exercises: CatalogueExercise[], trailing: (exercise: CatalogueExercise) => ReactNode = doneLabel) => <ul>
    {exercises.map((exercise) => <li key={exercise.id}>
      <button type="button" onClick={() => pick({ kind: 'catalogue', exerciseId: exercise.id, name: exercise.name, defaultKind: exercise.defaultKind, equipment: exercise.equipment })}
        className={`${TOUCH_MIN_CLASS} flex w-full items-center justify-between gap-3 border-b border-line py-3 text-left`}>
        <span className="min-w-0">
          <span className="block font-semibold">{exercise.name}</span>
          <span className="block text-xs text-ink-dim">{[exercise.equipment, exercise.primaryMuscles.join(', ') || null].filter((fact) => fact != null).join(' · ')}</span>
        </span>
        {trailing(exercise) != null && <span className="shrink-0 text-xs text-ink-dim">{trailing(exercise)}</span>}
      </button>
    </li>)}
  </ul>
  const doneLabel = (exercise: CatalogueExercise) => {
    const count = usage.sessions.get(exercise.id)
    return count == null ? null : `Done ${count}×`
  }

  return <BottomSheet title={title} fullHeight initialFocus="input" returnFocus={props.returnFocus} onClose={props.onClose}
    action={<Button variant="ghost" onClick={props.onClose}>Close</Button>}>
    {swap && <p className="mb-4 text-sm text-ink-dim">
      {props.exercise.sets.some((set) => set.completed)
        ? `Your ${props.exercise.sets.filter((set) => set.completed).length} logged sets stay under ${props.exerciseName}; the rest move to the new exercise with weights cleared.`
        : 'Unlogged sets keep their reps and duration; weights are cleared for the new exercise.'}
    </p>}
    <input type="search" aria-label="Search exercises" placeholder="Search exercises" value={query}
      onChange={(event) => setQuery(event.target.value)}
      className={`${TOUCH_MIN_CLASS} w-full border border-line-strong bg-surface px-3`} />
    <div role="group" aria-label="Equipment" className="my-3 flex gap-2 overflow-x-auto">
      {EQUIPMENT.map(({ label, value }) => <button key={label} type="button" aria-pressed={equipment === value}
        onClick={() => setEquipment(value)} className={`${TOUCH_MIN_CLASS} shrink-0 border px-3 text-sm ${equipment === value ? 'border-ink text-ink bg-surface' : 'border-line text-ink-dim'}`}>{label}</button>)}
    </div>
    {prompt ? <>
      <RecentExercises usage={usage} rows={rows} />
      <p className="text-sm text-ink-dim">Type a name or pick equipment</p>
    </> : results === undefined ? <p className="text-sm text-ink-dim">Searching…</p> : <>
      {suggestions.length > 0 && <section aria-label="Same muscles, other equipment" className="mb-4">
        <h3 className="text-xs uppercase tracking-widest text-ink-dim">Same muscles, other equipment</h3>
        {rows(suggestions)}
      </section>}
      <section aria-label="All exercises">
        <h3 className="text-xs uppercase tracking-widest text-ink-dim">All exercises</h3>
        {shown?.length === 0 ? <p className="py-3 text-sm text-ink-dim">No exercises match.</p> : rows(shown ?? [])}
      </section>
      {capped && <p className="py-3 text-sm text-ink-dim">Showing 50 of {matches!.length}. Type to narrow.</p>}
    </>}
    {trimmed.length > 0 && trimmed.length <= MAX_CUSTOM_NAME && <button type="button"
      onClick={() => pick({ kind: 'custom', customName: trimmed })}
      className={`${TOUCH_MIN_CLASS} mt-3 w-full border border-dashed border-line-strong px-3 py-2 text-left`}>Add “{trimmed}” by name</button>}
  </BottomSheet>
}
