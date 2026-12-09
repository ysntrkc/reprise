import type { MetricType, PersonalRecord, RecordType } from './schema'

/** The default is the first offered, in this order (spec §4.2). */
export const METRIC_ORDER: readonly MetricType[] = ['EST_ONE_REP_MAX', 'TOP_SET_WEIGHT', 'TOTAL_VOLUME', 'DURATION', 'DISTANCE']

export const METRIC_LABELS: Readonly<Record<MetricType, string>> = {
  EST_ONE_REP_MAX: 'e1RM',
  TOP_SET_WEIGHT: 'Top set',
  TOTAL_VOLUME: 'Volume',
  DURATION: 'Time',
  DISTANCE: 'Distance',
}

/** Board headline priority and the detail list's order (spec §4.1). */
export const RECORD_ORDER: readonly RecordType[] = ['EST_1RM', 'MAX_WEIGHT', 'MAX_VOLUME', 'MAX_DURATION', 'MAX_DISTANCE', 'MAX_REPS']

export const RECORD_LABELS: Readonly<Record<RecordType, string>> = {
  EST_1RM: 'e1RM',
  MAX_WEIGHT: 'Top weight',
  MAX_VOLUME: 'Volume',
  MAX_DURATION: 'Longest',
  MAX_DISTANCE: 'Farthest',
  MAX_REPS: 'Reps',
}

/**
 * Which series a record proves non-empty. `MAX_REPS` has no metric. A metric whose record is absent
 * could only return an empty series, so it is never offered (spec §4.2).
 */
const METRIC_FOR_RECORD: Readonly<Partial<Record<RecordType, MetricType>>> = {
  EST_1RM: 'EST_ONE_REP_MAX',
  MAX_WEIGHT: 'TOP_SET_WEIGHT',
  MAX_VOLUME: 'TOTAL_VOLUME',
  MAX_DURATION: 'DURATION',
  MAX_DISTANCE: 'DISTANCE',
}

export const HEADLINE_COUNT = 2

export function offeredMetrics(records: readonly PersonalRecord[]): MetricType[] {
  const proven = new Set(records.map((record) => METRIC_FOR_RECORD[record.recordType]))
  return METRIC_ORDER.filter((metric) => proven.has(metric))
}

/** The URL's metric when it is offered; otherwise the default; `null` when nothing is offered. */
export function resolveMetric(requested: string | null, offered: readonly MetricType[]): MetricType | null {
  return offered.find((metric) => metric === requested) ?? offered[0] ?? null
}

/** A new `URLSearchParams`. The default metric is the absence of the param. */
export function writeMetric(
  params: URLSearchParams,
  metric: MetricType,
  offered: readonly MetricType[],
): URLSearchParams {
  const next = new URLSearchParams(params)
  if (metric === offered[0]) next.delete('metric')
  else next.set('metric', metric)
  return next
}

export function inRecordOrder(records: readonly PersonalRecord[]): PersonalRecord[] {
  return [...records].sort((a, b) => RECORD_ORDER.indexOf(a.recordType) - RECORD_ORDER.indexOf(b.recordType))
}

export type BoardRow = {
  exerciseId: string
  exerciseName: string
  latestAchievedOn: string
  headline: PersonalRecord[]
}

/** Newest record first, so a record set today is on top when the user looks after training. */
export function boardRows(records: readonly PersonalRecord[]): BoardRow[] {
  const byExercise = new Map<string, { exerciseName: string; records: PersonalRecord[] }>()
  for (const record of records) {
    const existing = byExercise.get(record.exerciseId)
    byExercise.set(record.exerciseId, {
      exerciseName: record.exerciseName,
      records: [...(existing?.records ?? []), record],
    })
  }
  return [...byExercise.entries()]
    .map(([exerciseId, group]) => ({
      exerciseId,
      exerciseName: group.exerciseName,
      // ISO dates order correctly as strings.
      latestAchievedOn: group.records.reduce((latest, r) => (r.achievedOn > latest ? r.achievedOn : latest), ''),
      headline: inRecordOrder(group.records).slice(0, HEADLINE_COUNT),
    }))
    .sort(
      (a, b) =>
        b.latestAchievedOn.localeCompare(a.latestAchievedOn) || a.exerciseName.localeCompare(b.exerciseName),
    )
}
