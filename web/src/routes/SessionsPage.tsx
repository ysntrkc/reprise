import { formatDay, todayIn, toIsoDate } from '../features/stats/dates'
import { useLiveQuery } from 'dexie-react-hooks'
import { useRef, useState } from 'react'
import { Link, useSearchParams } from 'react-router'
import HistoryFilterSheet from '../components/session/HistoryFilterSheet'
import { TOUCH_MIN_CLASS } from '../components/ui/touch'
import { db, type MirroredRow } from '../db/schema'
import { usePlaces } from '../features/place/usePlaces'
import { useRoutines } from '../features/routine/hooks/useRoutines'
import {
  filterSessions,
  formatDuration,
  groupByWeek,
  sessionDurationSeconds,
  sessionTotals,
  type HistoryEntry,
  type SessionCriteria,
} from '../features/session/history'
import { criteriaFromParams, paramsFromCriteria } from '../features/session/historyParams'
import { useSessionHistory } from '../features/session/hooks/useSessionHistory'
import type { SessionDraft } from '../features/session/types'
import { useWeightUnit } from '../features/units/UnitProvider'
import { formatTonnage } from '../features/units/units'
import { useCorrectedClock } from '../lib/clock'

const NAMES_SHOWN = 3

/** `exerciseId → name`, for the catalogue entries across every row on screen (and the filter). */
function useCatalogueNames(ids: string[]): Record<string, string> {
  const key = [...new Set(ids)].join(',')
  const rows = useLiveQuery(
    async () => (key === '' ? [] : await db.exercises.bulkGet(key.split(','))),
    [key],
  )
  const found = (rows ?? []).filter((row): row is MirroredRow => row !== undefined)
  return Object.fromEntries(found.map((row) => [row.id, String(row.data.name)]))
}

/** "Bench Press, Row, Pull-up +2" — what the session was, not only when it was. */
function exerciseSummary(draft: SessionDraft, names: Record<string, string>): string {
  const all = draft.exercises.map((exercise) =>
    exercise.exerciseId != null ? (names[exercise.exerciseId] ?? 'Exercise') : (exercise.customName ?? 'Exercise'),
  )
  const shown = all.slice(0, NAMES_SHOWN).join(', ')
  const rest = all.length - NAMES_SHOWN
  return rest > 0 ? `${shown} +${rest}` : shown
}

/** "1 session could not be read." / "3 sessions could not be read." */
function unreadableMessage(count: number): string {
  return count === 1 ? '1 session could not be read.' : `${count} sessions could not be read.`
}

const plural = (count: number, word: string) => `${count} ${word}${count === 1 ? '' : 's'}`

const clockTime = (iso: string) =>
  new Date(iso).toLocaleTimeString('en-GB', { hour: '2-digit', minute: '2-digit', hour12: false })

type Chip = { key: string; label: string; clearLabel: string; clear: SessionCriteria }

function chipsFor(criteria: SessionCriteria, labels: { place?: string; routine?: string; exercise?: string }): Chip[] {
  const chips: Chip[] = []
  const add = (key: keyof SessionCriteria, label: string, clearLabel: string) =>
    chips.push({ key, label, clearLabel, clear: { ...criteria, [key]: null } })
  if (criteria.placeId !== null) add('placeId', labels.place ?? 'Place', 'Clear place filter')
  if (criteria.routineId !== null) add('routineId', labels.routine ?? 'Routine', 'Clear routine filter')
  if (criteria.exercise !== null) add('exercise', labels.exercise ?? 'Exercise', 'Clear exercise filter')
  if (criteria.from !== null) add('from', `From ${criteria.from}`, 'Clear from date filter')
  if (criteria.to !== null) add('to', `To ${criteria.to}`, 'Clear to date filter')
  return chips
}

export default function SessionsPage() {
  const [params, setParams] = useSearchParams()
  const [sheet, setSheet] = useState(false)
  const filterButton = useRef<HTMLButtonElement>(null)
  const criteria = criteriaFromParams(params)
  const view = useSessionHistory()
  const places = usePlaces(true)
  const routines = useRoutines(true)
  const unit = useWeightUnit()
  const now = useCorrectedClock()

  // Hooks run before the loading branch: a conditional hook is a rules-of-hooks violation, and the
  // empty list this computes over costs nothing.
  const entries: HistoryEntry[] = view === undefined ? [] : filterSessions(view.entries, criteria)
  const filterExerciseId = criteria.exercise?.kind === 'catalogue' ? [criteria.exercise.exerciseId] : []
  const names = useCatalogueNames([
    ...filterExerciseId,
    ...entries.flatMap((entry) =>
      entry.draft.exercises.map((exercise) => exercise.exerciseId).filter((id): id is string => id != null),
    ),
  ])

  const isFiltering = Object.values(criteria).some((value) => value !== null)
  const placeName = (id: string | null) => places?.find((place) => place.id === id)?.name
  const routineName = (id: string | null) => {
    const row = routines?.find((routine) => routine.id === id)
    return row === undefined ? undefined : String(row.data.name)
  }
  const chips = chipsFor(criteria, {
    place: placeName(criteria.placeId),
    routine: routineName(criteria.routineId),
    exercise:
      criteria.exercise?.kind === 'custom'
        ? criteria.exercise.customName
        : criteria.exercise
          ? names[criteria.exercise.exerciseId]
          : undefined,
  })
  const change = (next: SessionCriteria) => setParams(paramsFromCriteria(next), { replace: true })
  const weeks = groupByWeek(entries, toIsoDate(todayIn(new Date(now()))))

  return (
    <main className="pb-4">
      <header className="flex items-center justify-between px-5 pt-5 pb-3">
        <h1 className="font-condensed text-3xl font-semibold">History</h1>
        <button
          ref={filterButton}
          type="button"
          aria-haspopup="dialog"
          onClick={() => setSheet(true)}
          className={`${TOUCH_MIN_CLASS} rounded-control border border-line-strong px-4 font-semibold`}
        >
          {chips.length > 0 ? `Filters (${chips.length})` : 'Filters'}
        </button>
      </header>

      {chips.length > 0 && (
        <ul className="flex flex-wrap gap-2 px-5 pb-3">
          {chips.map((chip) => (
            <li key={chip.key} className="inline-flex min-h-touch items-center border border-line-strong bg-accent-tint pl-3 text-sm font-semibold">
              {chip.label}
              <button type="button" aria-label={chip.clearLabel} onClick={() => change(chip.clear)}
                className={`${TOUCH_MIN_CLASS} text-ink-dim`}>×</button>
            </li>
          ))}
        </ul>
      )}

      {view !== undefined && view.unreadable > 0 && (
        <p role="alert" className="mx-5 mb-3 border border-warn p-2 text-sm text-warn">
          {unreadableMessage(view.unreadable)}
        </p>
      )}

      {view === undefined ? (
        <p className="px-5 text-sm text-ink-dim">Loading…</p>
      ) : entries.length === 0 ? (
        // Two states, never one message: telling someone with two hundred sessions that they have
        // none yet is false, and hides the filter that caused it.
        <p className="px-5 text-sm text-ink-dim">
          {isFiltering ? 'No sessions match these filters.' : 'No sessions yet.'}
        </p>
      ) : (
        weeks.map((week) => (
          <section key={week.start} aria-labelledby={`week-${week.start}`}>
            <div className="flex flex-wrap items-baseline justify-between gap-x-2 px-5 pt-5 pb-2">
              <h2 id={`week-${week.start}`} className="text-xs font-semibold uppercase tracking-widest text-ink-dim">
                {week.range === '' ? week.label : `${week.label} · ${week.range}`}
              </h2>
              <span className="whitespace-nowrap text-xs font-semibold tracking-wide text-ink-dim">
                {[plural(week.sessions, 'session'), plural(week.sets, 'set'), week.tonnageKg > 0 ? formatTonnage(week.tonnageKg, unit) : null]
                  .filter((part) => part !== null)
                  .join(' · ')}
              </span>
            </div>
            <ul>
              {week.entries.map((entry) => (
                <li key={entry.id}>
                  <HistoryRow entry={entry} names={names} place={placeName(entry.draft.placeId)}
                    routine={routineName(entry.draft.routineId)} unit={unit} />
                </li>
              ))}
            </ul>
          </section>
        ))
      )}

      {sheet && (
        <HistoryFilterSheet criteria={criteria} onChange={change} returnFocus={filterButton}
          onClose={() => setSheet(false)} />
      )}
    </main>
  )
}

type RowProps = {
  entry: HistoryEntry
  names: Record<string, string>
  place: string | undefined
  routine: string | undefined
  unit: ReturnType<typeof useWeightUnit>
}

function HistoryRow({ entry, names, place, routine, unit }: RowProps) {
  const { draft } = entry
  const totals = sessionTotals(draft)
  const isDraft = draft.status === 'DRAFT'
  const [weekday, day] = formatDay(draft.performedOn).split(' ')
  const when = isDraft
    ? draft.startedAt != null ? `started ${clockTime(draft.startedAt)}` : null
    : formatDuration(sessionDurationSeconds(draft))
  const facts = [place, when].filter((part) => part != null && part !== '').join(' · ')
  return (
    <Link to={`/sessions/${entry.id}`}
      className="grid min-h-[72px] grid-cols-[48px_minmax(0,1fr)_auto] items-center gap-x-3 border-b border-line bg-surface py-2.5 pr-3 pl-5">
      <span className="grid justify-items-start leading-none">
        <span className="text-[11px] font-semibold uppercase tracking-widest text-ink-dim">
          {weekday}
        </span>
        <span className="font-condensed text-3xl font-bold tabular-nums">{day}</span>
      </span>
      <span className="grid min-w-0 gap-0.5">
        <span className="flex items-center gap-2 font-semibold">
          {routine ?? 'Session'}
          {isDraft && <span className="border border-accent-text px-1 text-xs text-accent-text">In progress</span>}
        </span>
        {facts !== '' && <span className="truncate text-sm text-ink-dim">{facts}</span>}
        {draft.exercises.length > 0 && <span className="truncate text-sm text-ink-dim">{exerciseSummary(draft, names)}</span>}
      </span>
      <span className="grid justify-items-end gap-0.5 tabular-nums">
        {totals.tonnageKg > 0 && <span className="font-condensed text-xl font-semibold">{formatTonnage(totals.tonnageKg, unit)}</span>}
        <span className="text-sm text-ink-dim">{plural(totals.sets, 'set')}</span>
      </span>
    </Link>
  )
}
