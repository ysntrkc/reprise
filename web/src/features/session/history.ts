import type { MirroredRow } from '../../db/schema'
import { safeParseMirroredSession } from './mirror'
import type { SessionDraft } from './types'

/**
 * One mirrored session, parsed. `id` and `version` come from the row envelope rather than the
 * draft: the envelope is what the mirror maintains, and `version` is the value `If-Match` carries
 * on a later edit.
 */
export type HistoryEntry = {
  id: string
  version: number
  draft: SessionDraft
}

/**
 * Which exercise the list is filtered to.
 *
 * Deliberately narrower than `ExercisePicker`'s `ExerciseChoice`, which also carries a display
 * `name`. A name cannot survive the round trip through a query string, and reconstructing one as
 * `''` would put a value in the type that is not the exercise's name. Names are resolved from the
 * mirror, where every other name on this screen is resolved.
 */
export type ExerciseFilter =
  | { kind: 'catalogue'; exerciseId: string }
  | { kind: 'custom'; customName: string }

/**
 * Named to match the server's `SessionSearchCriteria` (`from, to, placeId, routineId, exerciseId,
 * status, cursor, limit`). `cursor` and `limit` are pagination, which this screen does not do;
 * `status` is a scope decision recorded in spec §3.1.
 */
export type SessionCriteria = {
  /** Inclusive ISO date, `YYYY-MM-DD`. */
  from: string | null
  /** Inclusive ISO date, `YYYY-MM-DD`. */
  to: string | null
  placeId: string | null
  routineId: string | null
  exercise: ExerciseFilter | null
}

export const EMPTY_CRITERIA: SessionCriteria = {
  from: null,
  to: null,
  placeId: null,
  routineId: null,
  exercise: null,
}

/** A null criterion is "not filtering on this", never "match rows whose value is null". */
function matchesExercise(draft: SessionDraft, filter: ExerciseFilter): boolean {
  return draft.exercises.some((entry) =>
    filter.kind === 'catalogue'
      ? entry.exerciseId === filter.exerciseId
      : entry.customName !== null &&
        entry.customName.toLowerCase() === filter.customName.toLowerCase(),
  )
}

/**
 * Conjunctive: an entry survives only by satisfying every populated dimension.
 *
 * Dates compare lexicographically on the ISO string, which is correct for `YYYY-MM-DD` and avoids
 * constructing a `Date` whose timezone would be a second thing to get wrong. Both bounds are
 * inclusive, so a range whose ends are the same day selects that day.
 */
export function filterSessions(
  entries: HistoryEntry[],
  criteria: SessionCriteria,
): HistoryEntry[] {
  return entries.filter(({ draft }) => {
    if (criteria.from !== null && draft.performedOn < criteria.from) return false
    if (criteria.to !== null && draft.performedOn > criteria.to) return false
    if (criteria.placeId !== null && draft.placeId !== criteria.placeId) return false
    if (criteria.routineId !== null && draft.routineId !== criteria.routineId) return false
    if (criteria.exercise !== null && !matchesExercise(draft, criteria.exercise)) return false
    return true
  })
}

export type HistoryView = {
  entries: HistoryEntry[]
  /**
   * How many mirrored rows could not be read as sessions. Surfaced on screen rather than swallowed:
   * a history list that quietly renders 43 of someone's 44 sessions hides the fact that anything is
   * missing, from the user and from whoever later reads "a session disappeared" (spec §2.1).
   */
  unreadable: number
}

/**
 * Newest first, with any draft pinned above.
 *
 * Ordering compares parsed fields, not `row.data.performedOn`. The previous version ran
 * `String(data.performedOn)`, which yields the literal `"undefined"` for an absent value and sorts
 * that row above every real date — the mirrored-`undefined` defect fixed in `07b2bc7`.
 *
 * The `[...entries]` copy below is defensive, not currently observable: `toHistory` always passes
 * a freshly built array (it never sorts `rows` itself), so no caller today can tell whether this
 * function sorts in place or not. It stays because the project's immutability rule is never sort
 * in place, and `ordered` is a plain function that another caller could reuse directly later.
 */
function ordered(entries: HistoryEntry[]): HistoryEntry[] {
  return [...entries].sort((a, b) => {
    const draftFirst = Number(b.draft.status === 'DRAFT') - Number(a.draft.status === 'DRAFT')
    if (draftFirst !== 0) return draftFirst

    const byDate = b.draft.performedOn.localeCompare(a.draft.performedOn)
    return byDate !== 0 ? byDate : b.id.localeCompare(a.id)
  })
}

/**
 * Every mirrored row, parsed and ordered. `safeParseMirroredSession` replaces the raw cast this
 * project has re-introduced four times — see its own doc comment for the four sites that cast
 * caused to misread `undefined` as absent-but-typed.
 */
export function toHistory(rows: MirroredRow[]): HistoryView {
  const entries: HistoryEntry[] = []
  let unreadable = 0

  for (const row of rows) {
    const draft = safeParseMirroredSession(row.data)
    if (draft === null) {
      unreadable += 1
      continue
    }
    entries.push({ id: row.id, version: row.version, draft })
  }

  return { entries: ordered(entries), unreadable }
}

export function sessionTotals(draft: SessionDraft): { sets: number; tonnageKg: number } {
  let sets = 0
  let tonnageKg = 0
  for (const exercise of draft.exercises) {
    for (const set of exercise.sets) {
      if (!set.completed || set.setType === 'WARMUP') continue
      sets += 1
      const weight = set.weightKg ?? 0
      const reps = set.reps ?? 0
      if (exercise.kind === 'STRENGTH' && weight > 0 && reps > 0) {
        tonnageKg += weight * reps * (set.perSide ? 2 : 1)
      }
    }
  }
  return { sets, tonnageKg }
}

export type WeekGroup = {
  /** Monday of the week, `YYYY-MM-DD` — the stable key. */
  start: string
  label: string
  /** "5–11 Oct"; empty when the label already is the range. */
  range: string
  entries: HistoryEntry[]
  sessions: number
  sets: number
  tonnageKg: number
}

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec']
const DAY_MS = 86_400_000

// UTC arithmetic on the date parts only: the strings are already local calendar dates, so no
// timezone or DST can shift them.
const toMs = (iso: string) => Date.parse(`${iso}T00:00:00Z`)
const fromMs = (ms: number) => new Date(ms).toISOString().slice(0, 10)

function mondayOf(iso: string): string {
  const ms = toMs(iso)
  return fromMs(ms - ((new Date(ms).getUTCDay() + 6) % 7) * DAY_MS)
}

function rangeLabel(monday: string): string {
  const start = new Date(toMs(monday))
  const end = new Date(toMs(monday) + 6 * DAY_MS)
  const from = start.getUTCMonth() === end.getUTCMonth() ? `${start.getUTCDate()}` : `${start.getUTCDate()} ${MONTHS[start.getUTCMonth()]}`
  return `${from}–${end.getUTCDate()} ${MONTHS[end.getUTCMonth()]}`
}

/**
 * Monday-first weeks, newest first; inside a week the entries keep their given order (a draft
 * stays first). `today` is the device's corrected local date, `YYYY-MM-DD`.
 */
export function groupByWeek(entries: HistoryEntry[], today: string): WeekGroup[] {
  const thisMonday = mondayOf(today)
  const lastMonday = fromMs(toMs(thisMonday) - 7 * DAY_MS)
  const byWeek = new Map<string, HistoryEntry[]>()
  for (const entry of entries) {
    const key = mondayOf(entry.draft.performedOn)
    byWeek.set(key, [...(byWeek.get(key) ?? []), entry])
  }
  return [...byWeek.entries()]
    .sort(([a], [b]) => b.localeCompare(a))
    .map(([start, weekEntries]) => {
      const range = rangeLabel(start)
      const named = start === thisMonday ? 'This week' : start === lastMonday ? 'Last week' : null
      const totals = weekEntries.map((e) => sessionTotals(e.draft))
      return {
        start,
        label: named ?? range,
        range: named === null ? '' : range,
        entries: weekEntries,
        sessions: weekEntries.length,
        sets: totals.reduce((sum, t) => sum + t.sets, 0),
        tonnageKg: totals.reduce((sum, t) => sum + t.tonnageKg, 0),
      }
    })
}

/** "58 min", "1 h 04"; null when the duration is unknown. */
export function formatDuration(seconds: number | null | undefined): string | null {
  if (seconds == null) return null
  const minutes = Math.round(seconds / 60)
  return minutes < 60 ? `${minutes} min` : `${Math.floor(minutes / 60)} h ${String(minutes % 60).padStart(2, '0')}`
}

/**
 * The server only stores a `durationSeconds` a client sent (MCP, import), and the PWA never sends
 * one; fall back to the stamps the client did write.
 */
export function sessionDurationSeconds(draft: SessionDraft): number | null {
  if (draft.durationSeconds != null) return draft.durationSeconds
  if (draft.startedAt == null || draft.completedAt == null) return null
  const seconds = Math.round((Date.parse(draft.completedAt) - Date.parse(draft.startedAt)) / 1000)
  return seconds > 0 ? seconds : null
}
