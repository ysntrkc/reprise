import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'
import type { MirroredRow } from '../../db/schema'
import type { WeightUnit } from '../units/units'
import { baseWeight, historyFor, missStreak, pyramidMissStreak, sessionsBefore, type HistoryEntry } from './history'
import { prescribe, type PrescriptionContext } from './prescribe'
import { formatReason, formatStepSource } from './reason'
import { ruleFor, type RoutineEntry } from './rules'
import { stepDown, stepDownOne, stepUp, type StepInput } from './step'
import type { Reason, StepSource } from './types'
import { judge, judgePyramid } from './verdict'

// The Android app runs these same cases (contract/README.md): a rule changed here is changed there.
type Case = { name: string; expected: unknown } & Record<string, unknown>
const contract = JSON.parse(readFileSync(join(import.meta.dirname, '../../../../contract/progression.json'), 'utf8')) as Record<
  string,
  Case[]
>

type ScalarRule = 'LINEAR' | 'DOUBLE' | 'TIME'
const rows = (c: Case) => c.sessions as MirroredRow[]
const entries = (c: Case) => c.entries as HistoryEntry[]
const input = (c: Case) => c.input as StepInput

const run: Record<string, (c: Case) => unknown> = {
  historyFor: (c) => historyFor(rows(c), c.routineId as string, c.exerciseId as string),
  baseWeight: (c) => baseWeight(entries(c)),
  missStreak: (c) => missStreak(c.rule as ScalarRule, entries(c), c.baseKg as number),
  pyramidMissStreak: (c) => pyramidMissStreak(entries(c), c.baseWeightsKg as number[]),
  sessionsBefore: (c) => sessionsBefore(rows(c), c.performedOn as string, c.id as string | null).map((row) => row.id),
  judge: (c) => judge(c.rule as ScalarRule, c.entry as HistoryEntry),
  judgePyramid: (c) => judgePyramid(c.entry as HistoryEntry),
  ruleFor: (c) => ruleFor(c.entry as RoutineEntry),
  stepUp: (c) => stepUp(input(c)),
  stepDown: (c) => stepDown(input(c)),
  stepDownOne: (c) => stepDownOne(input(c)),
  prescribe: (c) => prescribe(c.entry as RoutineEntry, c.context as PrescriptionContext),
  formatReason: (c) => formatReason(c.reason as Reason, c.unit as WeightUnit),
  formatStepSource: (c) => formatStepSource(c.source as StepSource),
}

describe('contract/progression.json', () => {
  it('should_haveARunner_when_aCaseGroupExists', () => {
    // Given / When / Then
    expect(Object.keys(run).sort()).toEqual(Object.keys(contract).sort())
  })

  for (const [key, cases] of Object.entries(contract)) {
    it.each(cases)(`${key}: $name`, (c) => {
      // Given / When / Then
      expect(run[key]!(c)).toEqual(c.expected)
    })
  }
})
