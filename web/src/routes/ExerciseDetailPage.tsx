import { formatDay } from '../features/stats/dates'
import { useState } from 'react'
import { useLiveQuery } from 'dexie-react-hooks'
import { Link, useNavigate, useParams } from 'react-router'
import { api } from '../api/instance'
import { Attribution } from '../components/exercise/Attribution'
import { ExerciseImages } from '../components/exercise/ExerciseImages'
import { TOUCH_MIN_CLASS } from '../components/ui/touch'
import { db } from '../db/schema'
import { pullAfterWrite } from '../db/sync'
import { parseExercise, type CatalogueExercise } from '../features/exercise/catalogue'
import { deleteExercise } from '../features/exercise/writes'
import { lastTimeFor, setLabel, type LastTime } from '../features/exercise/usage'
import { usePlaces } from '../features/place/usePlaces'
import { useSessionHistory } from '../features/session/hooks/useSessionHistory'
import { LOGGING_KINDS } from '../features/session/kinds'
import { useWeightUnit } from '../features/units/UnitProvider'

/**
 * `undefined` is "the read has not resolved", `null` is "resolved, and this device holds no such
 * row". They are different screens, and conflating them shows "not found" during every load.
 */
function useMirroredExercise(id: string | undefined): CatalogueExercise | null | undefined {
  return useLiveQuery(async () => {
    if (id === undefined) return null
    const row = await db.exercises.get(id)
    return row === undefined ? null : parseExercise(row)
  }, [id])
}

function Muscles({ label, values }: { label: string; values: string[] }) {
  if (values.length === 0) return null
  return (
    <>
      <dt className="text-ink-dim">{label}</dt>
      <dd className="capitalize">{values.join(', ')}</dd>
    </>
  )
}

export default function ExerciseDetailPage() {
  const { id } = useParams()
  const navigate = useNavigate()
  const exercise = useMirroredExercise(id)
  const history = useSessionHistory()
  const places = usePlaces(true)
  const unit = useWeightUnit()
  const [menu, setMenu] = useState(false)

  const [confirming, setConfirming] = useState(false)
  const [deleting, setDeleting] = useState(false)
  const [error, setError] = useState<string | null>(null)

  // Same shape as the editor's save: write, then pull so the tombstone reaches the mirror through
  // its one read path, then leave. Only a failed DELETE surfaces and stays on the page; once the
  // delete has returned it succeeded, and the follow-up pull — a freshness convenience that never
  // rejects into here (`pullAfterWrite` records its own failures) — must not be reported as a
  // failed delete and strand the user on a row that is already gone. The `deleting` flag disables
  // the confirm button while the request is in flight — a second click would send a DELETE
  // against a now-consumed version and surface a spurious error.
  const remove = async (exerciseId: string, version: number) => {
    setError(null)
    setDeleting(true)
    try {
      await deleteExercise(api, exerciseId, version)
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : 'The exercise could not be deleted.')
      setDeleting(false)
      return
    }
    // `pullAfterWrite` records (never throws) a pull it cannot complete; the `.catch` is
    // belt-and-braces so a regression there could still never report a failed delete here.
    await pullAfterWrite(db, api).catch(() => {})
    void navigate('/exercises')
  }

  if (exercise === undefined) return <main className="p-4"><p>Loading…</p></main>
  if (exercise === null) {
    return (
      <main className="p-4">
        <p>This exercise is not on this device.</p>
        <Link to="/exercises" className="underline">Back to exercises</Link>
      </main>
    )
  }

  const last: LastTime | null = history !== undefined ? lastTimeFor(history.entries, exercise.id) : null
  const placeName = last?.placeId != null ? places?.find((place) => place.id === last.placeId)?.name : undefined
  const facts = [exercise.equipment, exercise.level, exercise.mechanic, exercise.force, exercise.category]
    .filter((fact) => fact != null)
  // BR-05: only a user-owned row is editable or deletable. A catalogue row has a null ownerId.
  const owned = exercise.ownerId !== null

  return (
    <main className="pb-6">
      <div className="flex items-center justify-between px-2 pt-2">
        <Link to="/exercises" aria-label="Back to exercises" className={`${TOUCH_MIN_CLASS} flex items-center justify-center px-3 text-xl`}>
          <span aria-hidden="true">←</span>
        </Link>
        {owned && (
          <button type="button" aria-label="More" aria-expanded={menu} onClick={() => setMenu(!menu)}
            className={`${TOUCH_MIN_CLASS} px-3 text-xl`}>⋯</button>
        )}
      </div>
      {menu && owned && (
        <div className="mx-5 mb-3 flex flex-col border border-line-strong bg-surface">
          <Link to={`/exercises/${exercise.id}/edit`} className={`${TOUCH_MIN_CLASS} flex items-center px-4`}>Edit</Link>
          <button type="button" onClick={() => { setMenu(false); setConfirming(true) }}
            className={`${TOUCH_MIN_CLASS} px-4 text-left text-warn`}>Delete…</button>
        </div>
      )}

      {confirming && (
        <div className="mx-5 mb-3 border border-warn bg-raise p-3">
          <p className="mb-2 text-sm">Delete this exercise? This cannot be undone.</p>
          <button type="button" disabled={deleting} onClick={() => void remove(exercise.id, exercise.version)} className={`${TOUCH_MIN_CLASS} mr-2 border border-line-strong px-3 disabled:opacity-50`}>Yes, delete</button>
          <button type="button" onClick={() => setConfirming(false)} className={`${TOUCH_MIN_CLASS} border border-line-strong px-3`}>Cancel</button>
        </div>
      )}
      {error !== null && <p role="alert" className="mx-5 mb-3 text-sm text-warn">{error}</p>}

      <header className="px-5 pb-3">
        <h1 className="font-condensed text-4xl font-semibold">{exercise.name}</h1>
        <ul aria-label="Facts" className="mt-2 flex flex-wrap gap-2 text-xs uppercase tracking-wide text-ink-dim">
          {facts.map((fact) => <li key={fact} className="border border-line px-2 py-1">{fact}</li>)}
          {owned && <li className="border border-accent-text px-2 py-1 text-accent-text">Mine</li>}
        </ul>
      </header>

      <div className="px-5"><ExerciseImages name={exercise.name} paths={exercise.imagePaths} source={exercise.source} /></div>

      <div className="flex flex-col gap-3 px-5 pt-4">
        {last !== null && (
          <section aria-labelledby="last-time" className="border border-line bg-surface p-3">
            <h2 id="last-time" className="text-xs font-semibold uppercase tracking-widest text-ink-dim">Your last time</h2>
            <p className="mt-1"><b>{formatDay(last.performedOn)}</b>{placeName !== undefined && ` · ${placeName}`}</p>
            <p className="font-condensed text-xl tabular-nums">{last.sets.map((set) => setLabel(set, unit)).join(' · ')}</p>
          </section>
        )}
        <Link to={`/stats/${exercise.id}`} className={`${TOUCH_MIN_CLASS} flex items-center justify-between border border-line-strong px-4 font-semibold`}>
          Progress <span aria-hidden="true">›</span>
        </Link>
      </div>

      <dl className="mt-4 grid grid-cols-[auto_1fr] gap-x-4 gap-y-1 px-5 text-sm">
        <Muscles label="Main" values={exercise.primaryMuscles} />
        <Muscles label="Also" values={exercise.secondaryMuscles} />
        <Muscles label="Logged as" values={[LOGGING_KINDS.find((kind) => kind.value === exercise.defaultKind)?.label ?? exercise.defaultKind]} />
      </dl>

      {exercise.instructions.length > 0 && (
        <section className="mt-4 px-5">
          <h2 className="mb-2 text-xs font-semibold uppercase tracking-widest text-ink-dim">How to</h2>
          <ol className="flex list-decimal flex-col gap-2 pl-5">
            {exercise.instructions.map((step) => <li key={step}>{step}</li>)}
          </ol>
        </section>
      )}

      <div className="px-5"><Attribution exercise={exercise} /></div>
    </main>
  )
}
