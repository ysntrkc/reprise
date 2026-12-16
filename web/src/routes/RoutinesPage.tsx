import { formatDay, todayIn, toIsoDate } from '../features/stats/dates'
import { readWelcomeDone } from '../theme/preferences'
import { useLiveQuery } from 'dexie-react-hooks'
import { useRef, useState } from 'react'
import { Link, Navigate } from 'react-router'
import { db, SYNC_META_KEY, type MirroredRow } from '../db/schema'
import { useRoutines } from '../features/routine/hooks/useRoutines'
import { usePlaces } from '../features/place/usePlaces'
import { useCorrectedClock } from '../lib/clock'
import { formatDuration, sessionDurationSeconds, sessionTotals, toHistory } from '../features/session/history'
import { useWeightUnit } from '../features/units/UnitProvider'
import { formatTonnage } from '../features/units/units'
import Button from '../components/ui/Button'
import Icon from '../components/ui/Icon'
import StartSheet from '../components/routine/StartSheet'
import SharedWithYou from '../features/share/SharedWithYou'
import InstallNotice from '../components/InstallNotice'
import RecoveryCard from '../features/recovery/RecoveryCard'
import { useRecovery } from '../features/recovery/useRecovery'

function relativeDate(day: string, today: string): string {
  const days = Math.max(0, Math.round((Date.parse(today) - Date.parse(day)) / 86400000))
  return days === 0 ? 'today' : days === 1 ? 'yesterday' : `${days} days ago`
}

export default function RoutinesPage() {
  const heading = useRef<HTMLHeadingElement>(null)
  const [showArchived, setShowArchived] = useState(false)
  const [selected, setSelected] = useState<{ routine: MirroredRow | null } | null>(null)
  const returnFocus = useRef<HTMLButtonElement>(null)
  const routines = useRoutines(true)
  const sessions = useLiveQuery(() => db.workoutSessions.toArray(), [])
  const places = usePlaces(true)
  const now = useCorrectedClock()
  const unit = useWeightUnit()
  const recoveryState = useRecovery()
  const welcome = useLiveQuery(async () => {
    const [meta, routineCount, sessionCount] = await Promise.all([
      db.meta.get(SYNC_META_KEY), db.routines.count(), db.workoutSessions.count(),
    ])
    return meta?.lastCompletedPullAt != null && routineCount === 0 && sessionCount === 0
  }, [])

  if (welcome && !readWelcomeDone()) return <Navigate to="/welcome" replace />
  if (!routines || !sessions || !places) return <p className="p-5">Loading…</p>

  const today = toIsoDate(todayIn(new Date(now())))
  const history = toHistory(sessions.filter(row => row.deletedAt == null))
  const newest = [...history.entries].sort((a, b) =>
    (b.draft.startedAt ?? b.draft.performedOn).localeCompare(a.draft.startedAt ?? a.draft.performedOn) || b.id.localeCompare(a.id))
  const live = newest.find(entry => entry.draft.status === 'DRAFT')
  const last = [...history.entries].filter(entry => entry.draft.status === 'COMPLETED').sort((a, b) =>
    (b.draft.completedAt ?? b.draft.performedOn).localeCompare(a.draft.completedAt ?? a.draft.performedOn) || b.id.localeCompare(a.id))[0]
  const latest = new Map<string, string>()
  for (const { draft } of history.entries) {
    const id = draft.routineId
    if (id != null && draft.performedOn > (latest.get(id) ?? '')) latest.set(id, draft.performedOn)
  }
  const liveSets = live == null ? 0 : sessionTotals(live.draft).sets
  const lastDone = (id: string) => latest.get(id) ?? ''
  const ordered = routines.filter(row => row.deletedAt == null).sort((a, b) =>
    Number(a.data.archived === true) - Number(b.data.archived === true) ||
    lastDone(a.id).localeCompare(lastDone(b.id)) || String(a.data.name).localeCompare(String(b.data.name)))
  const archivedCount = ordered.filter(row => row.data.archived === true).length
  const active = ordered.filter(row => row.data.archived !== true)
  const recovery = recoveryState.status === 'READY' && recoveryState.recovery.hasRecentSession
    ? recoveryState.recovery : null
  const nextRoutine = recovery === null ? undefined : active[0]
  const placeName = (id: string | null) => places.find(place => place.id === id)?.name ?? 'No place'
  const sessionName = (id: string | null) => {
    const name = routines.find(row => row.id === id)?.data.name
    return typeof name === 'string' ? name : 'Session'
  }
  const open = (routine: MirroredRow | null, trigger: HTMLButtonElement) => {
    returnFocus.current = trigger
    setSelected({ routine })
  }
  const routineButton = (row: MirroredRow, featured = false) => {
    const day = lastDone(row.id)
    const count = Array.isArray(row.data.exercises) ? row.data.exercises.length : 0
    return <button type="button" onClick={event => open(row, event.currentTarget)}
      className={`min-h-touch w-full text-left ${featured ? 'grid grid-cols-[minmax(0,1fr)_auto] gap-x-3 border border-line bg-surface p-3' : 'border-b border-line px-5 py-4'}`}>
      {featured && <span className="col-span-2 font-condensed text-xs uppercase tracking-widest text-ink-dim">Next routine</span>}
      <span className={`block font-semibold ${featured ? 'text-lg' : ''}`}>{String(row.data.name)}</span>
      <span className="block text-sm text-ink-dim">{count} {count === 1 ? 'exercise' : 'exercises'} · {placeName(typeof row.data.placeId === 'string' ? row.data.placeId : null)} · {day ? `last ${relativeDate(day, today)}` : 'never done'}</span>
      {featured && <Icon name="chevron" className="col-start-2 row-span-2 row-start-2 size-4 -rotate-90 self-center text-ink-dim" />}
    </button>
  }
  const rows = (items: MirroredRow[], archived = false) => <ul className={archived ? 'opacity-60' : ''}>
    {items.map(row => <li key={row.id}>{routineButton(row)}</li>)}
  </ul>

  return <div className="pb-5 text-ink">
    <header className="flex items-center justify-between px-5 py-4">
      <h1 ref={heading} tabIndex={-1} className="font-condensed text-4xl font-semibold">Today</h1>
      <span className="text-xs uppercase tracking-widest text-ink-dim">{formatDay(today)}</span>
    </header>
    {history.unreadable > 0 && <p role="alert" className="px-5 text-warn">{history.unreadable} sessions could not be read on this device.</p>}
    {live && <section aria-label="In progress" className="mx-5 border border-line-strong bg-surface p-4">
      <p className="text-xs uppercase tracking-widest text-ink-dim">In progress · started {live.draft.startedAt ? new Date(live.draft.startedAt).toLocaleTimeString(undefined, { hour: '2-digit', minute: '2-digit', hour12: false }) : '—'}</p>
      <h2 className="mt-3 text-xl font-semibold">{sessionName(live.draft.routineId)}</h2>
      <p className="mb-4 text-sm text-ink-dim">{placeName(live.draft.placeId)} · {live.draft.exercises.filter(exercise => exercise.sets.some(set => set.completed)).length} of {live.draft.exercises.length} {live.draft.exercises.length === 1 ? 'exercise' : 'exercises'} · {liveSets} {liveSets === 1 ? 'set' : 'sets'} logged</p>
      <Link to={`/sessions/${live.id}`} className="flex min-h-14 items-center justify-center bg-accent-bg px-4 font-semibold text-accent-ink">Resume</Link>
    </section>}
    <InstallNotice returnFocus={heading} />
    <SharedWithYou />
    {nextRoutine && <div className="mx-5">{routineButton(nextRoutine, true)}</div>}
    {recovery && <RecoveryCard recovery={recovery} />}
    {(nextRoutine === undefined || active.length > 1) && <>
      <div className="flex justify-between px-5 pt-6 pb-2 text-xs text-ink-dim">
        <h2 className="uppercase tracking-widest">Routines</h2><span>Longest ago first</span>
      </div>
      {active.length === 0 && <p className="px-5 py-3 text-ink-dim">No routines yet.</p>}
      {rows(nextRoutine === undefined ? active : active.slice(1))}
    </>}
    <div className="flex flex-col gap-3 p-5">
      <Button variant="secondary" onClick={event => open(null, event.currentTarget)}>Empty session</Button>
      <Link to="/routines/new" className="flex min-h-touch items-center justify-center border border-dashed border-line-strong px-4 text-ink-dim">+ New routine</Link>
    </div>
    {last && <Link to={`/sessions/${last.id}`} className="mx-5 flex min-h-touch flex-col gap-1 border-t border-line py-4">
      <span className="text-xs uppercase tracking-widest text-ink-dim">Last session</span>
      <span><b>{sessionName(last.draft.routineId)}</b> · {formatDay(last.draft.performedOn)} · {placeName(last.draft.placeId)}</span>
      <span className="text-sm text-ink-dim">{formatTonnage(sessionTotals(last.draft).tonnageKg, unit)} moved in {formatDuration(sessionDurationSeconds(last.draft)) ?? '—'}</span>
    </Link>}
    {(archivedCount > 0 || showArchived) && <div className="px-5"><Button variant="ghost" aria-expanded={showArchived} onClick={() => setShowArchived(!showArchived)}>
      {showArchived ? 'Hide archived' : `Show archived (${archivedCount})`}
    </Button></div>}
    {showArchived && rows(ordered.filter(row => row.data.archived === true), true)}
    {selected && <StartSheet routineId={selected.routine?.id ?? null} returnFocus={returnFocus} onClose={() => setSelected(null)} />}
  </div>
}
