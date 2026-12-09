import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'
import type { MirroredRow } from '../../db/schema'
import { formatDuration as clockDuration, formatNumber, formatSignedValue, formatValue } from '../stats/format'
import type { WeightUnit } from '../units/units'
import { filterSessions, formatDuration, groupByWeek, sessionDurationSeconds, sessionTotals, toHistory, type HistoryEntry, type SessionCriteria } from './history'
import { formatRecordValue } from './recordFormat'
import { estimatedOneRepMax, exerciseSets, poolFor, recordsForSet, sessionStart, type PoolSet, type RecordHit } from './records'
import { bestWorkingSet, summarise } from './summary'
import type { SessionDraft, SetDraft } from './types'

// The Android app runs these same cases (contract/README.md): a rule changed here is changed there.
type Case = { name: string; expected: unknown } & Record<string, unknown>
const read = (file: string) =>
  JSON.parse(readFileSync(join(import.meta.dirname, `../../../../contract/${file}`), 'utf8')) as Record<string, Case[]>

const session = (c: Case, key = 'session') => c[key] as SessionDraft
const drafts = (c: Case, key: string) => c[key] as SessionDraft[]
const entries = (c: Case) => c.entries as HistoryEntry[]
const weightUnit = (c: Case) => c.weightUnit as WeightUnit

const run: Record<string, (c: Case) => unknown> = {
  estimatedOneRepMax: (c) => estimatedOneRepMax(c.weightKg as number, c.reps as number),
  recordsForSet: (c) => recordsForSet(c.set as SetDraft, c.exerciseId as string, c.earlier as PoolSet[]),
  exerciseSets: (c) => exerciseSets(session(c), c.exerciseId as string),
  // JSON has no NaN: an unreadable start is null.
  sessionStart: (c) => { const ms = sessionStart(session(c)); return Number.isNaN(ms) ? null : ms },
  poolFor: (c) => poolFor(drafts(c, 'sessions'), session(c, 'current'), c.exerciseId as string, c.setIndex as number),
  formatRecordValue: (c) => formatRecordValue(c.hit as RecordHit, c.unit as WeightUnit),
  summarise: (c) => summarise(session(c), drafts(c, 'history'), c.unit as WeightUnit),
  bestWorkingSet: (c) => bestWorkingSet(session(c), c.exerciseId as string),
  filterSessions: (c) => filterSessions(entries(c), c.criteria as SessionCriteria),
  toHistory: (c) => toHistory(c.rows as MirroredRow[]),
  sessionTotals: (c) => sessionTotals(session(c)),
  groupByWeek: (c) => groupByWeek(entries(c), c.today as string),
  formatDuration: (c) => formatDuration(c.seconds as number | null),
  sessionDurationSeconds: (c) => sessionDurationSeconds(session(c)),
  formatValue: (c) => formatValue(c.value as number, c.unit as string, weightUnit(c)),
  formatSignedValue: (c) => formatSignedValue(c.value as number, c.unit as string, weightUnit(c)),
  formatNumber: (c) => formatNumber(c.value as number),
  clockDuration: (c) => clockDuration(c.seconds as number),
}

const files = ['session-summary.json', 'session-history.json']

describe.each(files)('contract/%s', (file) => {
  for (const [key, cases] of Object.entries(read(file))) {
    it.each(cases)(`${key}: $name`, (c) => {
      // Given / When / Then
      expect(run[key]!(c)).toEqual(c.expected)
    })
  }
})

it('should_haveARunner_when_aCaseGroupExists', () => {
  // Given / When / Then
  expect(Object.keys(run).sort()).toEqual(files.flatMap((file) => Object.keys(read(file))).sort())
})
