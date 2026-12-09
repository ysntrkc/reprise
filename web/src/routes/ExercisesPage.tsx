import { useRef, useState } from 'react'
import { Link } from 'react-router'
import { MoreSheet, MuscleSheet } from '../components/exercise/LibraryFilterSheets'
import { TOUCH_MIN_CLASS } from '../components/ui/touch'
import { EMPTY_CRITERIA, rankExercises, type ExerciseCriteria } from '../features/exercise/filter'
import { useExerciseLibrary } from '../features/exercise/hooks/useExerciseLibrary'
import { useExerciseUsage } from '../features/exercise/hooks/useExerciseUsage'

const RECENT_COUNT = 5

const chip = (pressed: boolean) =>
  `${TOUCH_MIN_CLASS} shrink-0 border px-3 text-sm capitalize ${pressed ? 'border-line-strong bg-accent-tint text-ink' : 'border-line text-ink-dim'}`

export default function ExercisesPage() {
  const [criteria, setCriteria] = useState<ExerciseCriteria>(EMPTY_CRITERIA)
  const [sheet, setSheet] = useState<'muscle' | 'more' | null>(null)
  const muscleButton = useRef<HTMLButtonElement>(null)
  const moreButton = useRef<HTMLButtonElement>(null)
  const view = useExerciseLibrary(criteria)
  const usage = useExerciseUsage()

  const set = <K extends keyof ExerciseCriteria>(key: K, value: ExerciseCriteria[K]) =>
    setCriteria((current) => ({ ...current, [key]: value }))

  const idle = criteria.q.trim() === '' && criteria.equipment === null && criteria.muscle === null
    && criteria.category === null && criteria.level === null && !criteria.ownedOnly
  const recent = idle && view !== undefined
    ? usage.ids.slice(0, RECENT_COUNT)
      .map((id) => view.all.find((exercise) => exercise.id === id))
      .filter((exercise) => exercise !== undefined)
    : []
  const exercises = view && rankExercises(view.exercises, criteria.q, usage.sessions)
  const moreActive = criteria.category !== null || criteria.level !== null

  return (
    <main className="pb-4">
      <header className="flex items-center justify-between px-5 pt-5 pb-3">
        <h1 className="font-condensed text-3xl font-semibold">Exercises</h1>
        <Link to="/exercises/new" className={`${TOUCH_MIN_CLASS} flex items-center border border-line-strong px-4 font-semibold`}>New</Link>
      </header>

      <div className="px-5 pb-3">
        <input type="search" aria-label="Search exercises" placeholder="Search exercises" value={criteria.q}
          onChange={(event) => set('q', event.target.value)}
          className={`${TOUCH_MIN_CLASS} w-full border border-line-strong bg-surface px-3`} />
      </div>

      <div role="group" aria-label="Filters" className="flex gap-2 overflow-x-auto px-5 pb-3">
        <button type="button" aria-pressed={criteria.ownedOnly} onClick={() => set('ownedOnly', !criteria.ownedOnly)}
          className={chip(criteria.ownedOnly)}>Mine</button>
        {(view?.facets.equipment ?? []).map((equipment) => (
          <button key={equipment} type="button" aria-pressed={criteria.equipment === equipment}
            onClick={() => set('equipment', criteria.equipment === equipment ? null : equipment)}
            className={chip(criteria.equipment === equipment)}>{equipment}</button>
        ))}
        <button ref={muscleButton} type="button" aria-haspopup="dialog" aria-pressed={criteria.muscle !== null}
          onClick={() => setSheet('muscle')} className={chip(criteria.muscle !== null)}>
          {criteria.muscle ?? 'Muscle'} ▾
        </button>
        <button ref={moreButton} type="button" aria-haspopup="dialog" aria-pressed={moreActive}
          onClick={() => setSheet('more')} className={chip(moreActive)}>More ▾</button>
      </div>

      {recent.length > 0 && (
        <section aria-labelledby="recent-heading" className="pb-3">
          <h2 id="recent-heading" className="px-5 pb-2 text-xs font-semibold uppercase tracking-widest text-ink-dim">Recently used</h2>
          <div className="flex gap-2 overflow-x-auto px-5">
            {recent.map((exercise) => (
              <Link key={exercise.id} to={`/exercises/${exercise.id}`}
                className={`${TOUCH_MIN_CLASS} flex shrink-0 items-center border border-line px-3 text-sm`}>{exercise.name}</Link>
            ))}
          </div>
        </section>
      )}

      {/* Three states, as `ExercisePicker` documents: loading, resolved-and-empty, resolved. */}
      {view === undefined || exercises === undefined ? (
        <p className="px-5 text-sm text-ink-dim">Loading…</p>
      ) : (
        <>
          <p className="px-5 pb-2 text-xs font-semibold uppercase tracking-widest text-ink-dim">
            {idle ? 'All exercises' : `${exercises.length} match${exercises.length === 1 ? '' : 'es'}`}
          </p>
          {exercises.length === 0 ? (
            <p className="px-5 text-sm text-ink-dim">
              No exercises match.{' '}
              <button type="button" onClick={() => setCriteria(EMPTY_CRITERIA)} className="min-h-touch font-semibold text-ink underline">Clear filters</button>
            </p>
          ) : (
            <ul aria-label="Exercises">
              {exercises.map((exercise) => (
                <li key={exercise.id}>
                  <Link to={`/exercises/${exercise.id}`}
                    className="grid min-h-[60px] grid-cols-[minmax(0,1fr)_auto] items-center gap-x-3 border-b border-line bg-surface px-5 py-2">
                    <span className="grid min-w-0">
                      <span className="font-semibold">{exercise.name}</span>
                      {(exercise.equipment !== null || exercise.primaryMuscles.length > 0) && (
                        <span className="truncate text-sm text-ink-dim">
                          {[exercise.equipment, exercise.primaryMuscles[0]].filter((fact) => fact != null).join(' · ')}
                        </span>
                      )}
                    </span>
                    {exercise.ownerId !== null && (
                      <span className="border border-accent-text px-1 text-xs text-accent-text">Mine</span>
                    )}
                  </Link>
                </li>
              ))}
            </ul>
          )}
        </>
      )}

      {sheet === 'muscle' && view && (
        <MuscleSheet muscles={view.facets.muscles} value={criteria.muscle} returnFocus={muscleButton}
          onPick={(value) => { set('muscle', value); setSheet(null) }} onClose={() => setSheet(null)} />
      )}
      {sheet === 'more' && view && (
        <MoreSheet categories={view.facets.categories} levels={view.facets.levels}
          category={criteria.category} level={criteria.level} returnFocus={moreButton}
          onCategory={(value) => set('category', value)} onLevel={(value) => set('level', value)}
          onClose={() => setSheet(null)} />
      )}
    </main>
  )
}
