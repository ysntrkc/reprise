import { useMemo, useState, type RefObject } from 'react'
import { useLiveQuery } from 'dexie-react-hooks'
import { Link, useNavigate } from 'react-router'
import { db } from '../../db/schema'
import OpenSessionSheet from '../session/OpenSessionSheet'
import BottomSheet from '../ui/BottomSheet'
import Button from '../ui/Button'
import PlacePicker from '../../features/place/PlacePicker'
import { useDefaultPlaceId } from '../../features/place/useDefaultPlace'
import { useStartSession } from '../../features/session/useStartSession'
import { previewFrom } from '../../features/session/start'
import { useCorrectedClock } from '../../lib/clock'
import { todayIn, toIsoDate } from '../../features/stats/dates'
import { duplicateRoutine, updateRoutine } from '../../features/routine/writes'
import { draftFromRowData } from '../../features/routine/draft'
import { entryFigure } from '../../features/routine/perSet'
import { useWeightUnit } from '../../features/units/UnitProvider'
import { formatWeight } from '../../features/units/units'
import type { SessionExerciseDraft } from '../../features/session/types'

type Props = { routineId: string | null; returnFocus: RefObject<HTMLButtonElement | null>; onClose: () => void }

export default function StartSheet({ routineId, returnFocus, onClose }: Props) {
  const [placeOverride, setPlaceOverride] = useState<string | null | undefined>(undefined)
  const [menu, setMenu] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const now = useCorrectedClock()
  const unit = useWeightUnit()
  const start = useStartSession()
  const navigate = useNavigate()
  const routine = useLiveQuery(async () => routineId ? await db.routines.get(routineId) : null, [routineId])
  const mirrors = start.mirrors
  const defaultPlace = useDefaultPlaceId()
  // An empty session gets the usual place; a routine keeps its own, or none.
  const ownPlace = routineId === null ? defaultPlace : typeof routine?.data.placeId === 'string' ? routine.data.placeId : null
  const placeId = placeOverride === undefined ? (ownPlace ?? null) : placeOverride
  const previewDay = toIsoDate(todayIn(new Date(now())))
  const draft = useMemo(() => routine && mirrors ? previewFrom(routine, placeId, previewDay, mirrors) : null,
    [routine, placeId, mirrors, previewDay])
  const name = routine ? String(routine.data.name) : 'session'
  // Composition numbers exercises by routine order, so position i is the i-th entry by orderIndex.
  const plannedReps = [...((routine?.data.exercises ?? []) as { orderIndex?: number; targetSetReps?: string[] }[])]
    .sort((a, b) => (a.orderIndex ?? 0) - (b.orderIndex ?? 0)).map((entry) => entry.targetSetReps)
  const missing = mirrors !== undefined && routineId !== null && (routine == null || routine.deletedAt != null)
  const close = () => { if (!busy) onClose() }
  const begin = async () => {
    if (busy) return
    setBusy(true)
    const id = routineId ? await start.startFrom(routineId, placeId) : await start.startBlank(placeId)
    setBusy(false)
    if (id) { onClose(); void navigate(`/sessions/${id}`) }
  }
  const mutate = async (action: 'duplicate' | 'archive') => {
    if (!routineId || busy) return
    setBusy(true)
    setError(null)
    try {
      if (action === 'duplicate') await duplicateRoutine(db, routineId, now())
      else {
        const live = await db.routines.get(routineId)
        if (!live || live.deletedAt != null) throw new Error('Routine no longer available')
        await updateRoutine(db, routineId, { ...draftFromRowData(live.data), archived: live.data.archived !== true }, now(), live.version)
      }
      onClose()
    } catch {
      setError(action === 'duplicate' ? 'Could not duplicate. Try again.' : 'Could not update routine. Try again.')
    } finally { setBusy(false) }
  }
  const exerciseRow = (exercise: SessionExerciseDraft) => {
    const set = exercise.sets[0]
    const count = exercise.targetSets ?? exercise.sets.length
    // Only the routine's own plan is a pyramid; reps that differ because history supplied them are not.
    const planned = plannedReps[exercise.orderIndex]
    const target = exercise.kind !== 'STRENGTH' ? `${count} × ${exercise.targetDurationSeconds ?? set?.durationSeconds ?? '—'} s`
      : planned != null ? entryFigure({ targetSetReps: planned })
        : `${count} × ${exercise.targetReps ?? set?.repsLabel ?? set?.reps ?? '—'}`
    const mirrorName = mirrors?.exercises.find(row => row.id === exercise.exerciseId)?.data.name
    const exerciseName = exercise.customName ?? (typeof mirrorName === 'string' ? mirrorName : 'Exercise')
    return <li key={exercise.id} className="flex min-h-touch items-center justify-between gap-3 border-b border-line py-3">
      <div><span className="block font-semibold">{exerciseName}</span><span className="block text-sm text-ink-dim">{target}</span></div>
      <span className="font-condensed text-xl">{set?.weightKg != null ? formatWeight(set.weightKg, unit, { signed: exercise.bodyweight }) : exercise.bodyweight ? 'bodyweight' : exercise.kind === 'HOLD' ? 'hold' : '—'}</span>
    </li>
  }
  const groups: SessionExerciseDraft[][] = []
  for (const exercise of draft?.exercises ?? []) {
    const previous = groups.at(-1)
    if (exercise.supersetGroup != null && previous?.[0]?.supersetGroup === exercise.supersetGroup) previous.push(exercise)
    else groups.push([exercise])
  }

  if (start.openSession) return <OpenSessionSheet name={start.openSession.name} onResume={start.resumeOpen}
    onStartAnyway={start.startAnyway} onClose={start.cancelOpen} returnFocus={returnFocus} />

  return <BottomSheet title={routine ? name : 'Empty session'} ariaLabel={`Start ${name}`}
    returnFocus={returnFocus} onClose={close}
    action={<div className="flex">{routine && <Button variant="ghost" aria-label="More" aria-expanded={menu} disabled={busy} onClick={() => setMenu(!menu)}>⋯</Button>}
      <Button variant="ghost" onClick={close} disabled={busy}>Close</Button></div>}
    footer={<div className="flex gap-3">
      {routine && <Link to={`/routines/${routine.id}`} className="flex min-h-14 items-center justify-center border border-line-strong px-5 font-semibold">Edit</Link>}
      <Button size="lg" className="flex-1" disabled={busy || !start.ready || mirrors === undefined || missing} onClick={() => void begin()}>Start {name}</Button>
    </div>}>
    {menu && routine && <div className="my-2 flex flex-col border border-line-strong bg-surface">
      <Link to={`/routines/${routine.id}`} className="flex min-h-touch items-center px-4">Edit routine</Link>
      <Button variant="ghost" disabled={busy} onClick={() => void mutate('duplicate')}>Duplicate</Button>
      <Button variant="ghost" disabled={busy} onClick={() => void mutate('archive')}>{routine.data.archived === true ? 'Unarchive' : 'Archive'}</Button>
    </div>}
    <PlacePicker label="Place" value={placeId} onChange={setPlaceOverride} allowEmpty={routine?.data.placeId == null} emptyOptionLabel="No place" disabled={busy} quiet />
    {missing && <p role="alert" className="text-warn">This routine is no longer on this device.</p>}
    {mirrors === undefined && <p>Loading…</p>}
    {draft && <><h3 className="mt-4 text-xs uppercase tracking-widest text-ink-dim">Today</h3>
      {groups.map((group, index) => group.length > 1 ? <ul key={index} role="group" aria-label="Superset" className="my-2 border-l-2 border-line-strong pl-3">{group.map(exerciseRow)}</ul> : <ul key={index}>{group.map(exerciseRow)}</ul>)}
      <p className="mt-4 text-xs text-ink-dim">Weights come from your last {name} and its progression rules.</p>
    </>}
    {(error || start.error) && <p role="alert" className="mt-3 text-warn">{error ?? start.error}</p>}
  </BottomSheet>
}
