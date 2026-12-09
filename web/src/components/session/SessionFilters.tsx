import { useId } from 'react'
import ExercisePicker, { type ExerciseChoice } from '../../features/exercise/ExercisePicker'
import PlacePicker from '../../features/place/PlacePicker'
import { useRoutines } from '../../features/routine/hooks/useRoutines'
import { EMPTY_CRITERIA, type SessionCriteria } from '../../features/session/history'

type SessionFiltersProps = {
  criteria: SessionCriteria
  onChange: (next: SessionCriteria) => void
}

/**
 * The four controls of spec §3.1. Stateless: it renders the criteria it is given and emits a whole
 * new criteria object, so the single owner of filter state is `SessionsPage`, which keeps it in the
 * URL. A control that held its own copy would be a second source of truth to keep in step with the
 * query string.
 */
export default function SessionFilters({ criteria, onChange }: SessionFiltersProps) {
  const fromId = useId()
  const toId = useId()
  const routineIdFieldId = useId()
  const routines = useRoutines(true)

  const set = <K extends keyof SessionCriteria>(key: K, value: SessionCriteria[K]) =>
    onChange({ ...criteria, [key]: value })

  const pick = (choice: ExerciseChoice) =>
    set(
      'exercise',
      choice.kind === 'catalogue'
        ? { kind: 'catalogue', exerciseId: choice.exerciseId }
        : { kind: 'custom', customName: choice.customName },
    )

  const isFiltering = Object.values(criteria).some((value) => value !== null)

  return (
    <section className="mb-4 flex flex-col gap-2">
      <div className="grid grid-cols-2 gap-2">
        <div>
          <label htmlFor={fromId} className="mb-1 block text-sm font-medium">From</label>
          <input
            id={fromId}
            type="date"
            value={criteria.from ?? ''}
            onChange={(event) => set('from', event.target.value === '' ? null : event.target.value)}
            className="w-full rounded border p-2"
          />
        </div>
        <div>
          <label htmlFor={toId} className="mb-1 block text-sm font-medium">To</label>
          <input
            id={toId}
            type="date"
            value={criteria.to ?? ''}
            onChange={(event) => set('to', event.target.value === '' ? null : event.target.value)}
            className="w-full rounded border p-2"
          />
        </div>
        <div>
          {/* "Any place" rather than "No place": this is a filter scope, not a value being
              recorded — an empty selection means "not filtering by place", the same meaning the
              Routine `<select>` beside it gives its own empty option. */}
          <PlacePicker
            label="Place"
            value={criteria.placeId}
            onChange={(value) => set('placeId', value)}
            allowEmpty
            emptyOptionLabel="Any place"
          />
        </div>
        <div>
          <label htmlFor={routineIdFieldId} className="mb-1 block text-sm font-medium">Routine</label>
          <select
            id={routineIdFieldId}
            value={criteria.routineId ?? ''}
            onChange={(event) => set('routineId', event.target.value === '' ? null : event.target.value)}
            className="w-full rounded border p-2"
          >
            <option value="">Any routine</option>
            {(routines ?? []).map((routine) => (
              <option key={routine.id} value={routine.id}>{String(routine.data.name)}</option>
            ))}
          </select>
        </div>
      </div>

      <ExercisePicker label="Exercise" onPick={pick} />

      {isFiltering && (
        <button
          type="button"
          onClick={() => onChange(EMPTY_CRITERIA)}
          className="self-start rounded border px-3 py-2 text-sm"
        >
          Clear filters
        </button>
      )}
    </section>
  )
}
