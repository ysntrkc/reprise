import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it, vi } from 'vitest'
import type { MirroredRow } from '../../db/schema'
import { defaultPlaceId } from '../place/defaultPlace'
import type { Place } from '../place/types'
import type { RoutineEntry } from '../progression/rules'
import type { Prescription } from '../progression/types'
import { composeFromRoutine, frozenTargetWeightKg, splitTargetReps } from './compose'
import { eligibleSetsFor, lastValuesByExercise } from './lastValues'
import { effectivePlaceId, previewFrom, startDay, type StartMirrors } from './start'
import type { EligibleSet, SessionDraft } from './types'

// Ids are minted in order, so a case pins which id lands where.
const minted = vi.hoisted(() => ({ n: 0 }))
vi.mock('../../lib/uuidv7', () => ({ uuidv7: () => `id-${++minted.n}` }))
const mintId = () => `id-${++minted.n}`

// The Android app runs these same cases (contract/README.md): a rule changed here is changed there.
type Case = { name: string; expected: unknown } & Record<string, unknown>
const read = (file: string) =>
  JSON.parse(readFileSync(join(import.meta.dirname, `../../../../contract/${file}`), 'utf8')) as Record<string, Case[]>

const byExercise = <T,>(list: unknown, field: string) =>
  list == null ? undefined : new Map((list as Record<string, unknown>[]).map((item) => [item.exerciseId as string, item[field] as T]))
const rows = (c: Case) => c.sessions as MirroredRow[]

const run: Record<string, (c: Case) => unknown> = {
  eligibleSetsFor: (c) => eligibleSetsFor(rows(c), c.exerciseId as string),
  lastValuesByExercise: (c) =>
    [...lastValuesByExercise(rows(c), c.exerciseIds as string[])].map(([exerciseId, sets]) => ({ exerciseId, sets })),
  composeFromRoutine: (c) =>
    composeFromRoutine({
      routine: c.routine as MirroredRow,
      lastValues: byExercise<EligibleSet[]>(c.lastValues, 'sets')!,
      performedOn: c.performedOn as string,
      placeId: c.placeId as string | null,
      note: c.note as string | null,
      prescriptions: byExercise<Prescription>(c.prescriptions, 'prescription'),
      exercises: c.exercises as MirroredRow[] | undefined,
      mintId,
    }),
  frozenTargetWeightKg: (c) => frozenTargetWeightKg(c.prescription as Prescription | null, c.entry as RoutineEntry, c.hasHistory as boolean),
  splitTargetReps: (c) => splitTargetReps(c.target as string | null),
  startDay: (c) => startDay(c.stamp as string, c.offsetMinutes as number),
  previewFrom: (c) => previewFrom(c.routine as MirroredRow, c.placeId as string | null,
    c.performedOn as string, c.mirrors as StartMirrors),
  effectivePlaceId: (c) => effectivePlaceId(c.optionPlaceId as string | null, c.routinePlaceId),
  defaultPlaceId: (c) => defaultPlaceId(c.places as Place[], c.sessions as SessionDraft[]),
}

describe.each(['session-compose.json', 'last-values.json'])('contract/%s', (file) => {
  const contract = read(file)
  for (const [key, cases] of Object.entries(contract)) {
    it.each(cases)(`${key}: $name`, (c) => {
      // Given
      minted.n = 0

      // When / Then
      expect(run[key]!(c)).toEqual(c.expected)
    })
  }
})

it('should_haveARunner_when_aCaseGroupExists', () => {
  // Given / When / Then
  const groups = [...Object.keys(read('session-compose.json')), ...Object.keys(read('last-values.json'))]
  expect(Object.keys(run).sort()).toEqual(groups.sort())
})
