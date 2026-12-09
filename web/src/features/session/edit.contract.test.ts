import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'
import type { ExerciseChoice } from '../exercise/ExercisePicker'
import { tier, type StepInput } from '../progression/step'
import type { RestDefaults } from '../../theme/preferences'
import { addExercise, addWarmups, afterLog, firstCurrent, liveSetIndex, moveBlock, nextSet, removeExercise, removeSet, swapExercise } from './edit'
import { elapsedSeconds, type HoldTimerState } from './holdTimer'
import { adjust, pause, remainingMs, restFor, resume, type RestTimerState } from './restTimer'
import type { SessionDraft, SessionExerciseDraft, SetDraft } from './types'
import { warmupRungs, type WarmupRung } from './warmups'

// The Android app runs these same cases (contract/README.md): a rule changed here is changed there.
type Case = { name: string; expected: unknown } & Record<string, unknown>
const read = (file: string) =>
  JSON.parse(readFileSync(join(import.meta.dirname, `../../../../contract/${file}`), 'utf8')) as Record<string, Case[]>

// Ids are minted in order from 1 for each case, so a case pins which id lands where.
let minted = 0
const mintId = () => `id-${++minted}`
const draft = (c: Case) => c.draft as SessionDraft
const exercise = (c: Case) => c.exercise as SessionExerciseDraft
const exercises = (c: Case) => c.exercises as SessionExerciseDraft[]
const timer = (c: Case) => c.timer as RestTimerState | null
const now = (c: Case) => c.nowMs as number

const run: Record<string, (c: Case) => unknown> = {
  addExercise: (c) => addExercise(draft(c), c.choice as ExerciseChoice, mintId),
  liveSetIndex: (c) => liveSetIndex(exercise(c)),
  firstCurrent: (c) => firstCurrent(draft(c)),
  afterLog: (c) => afterLog(draft(c), c.exerciseId as string),
  moveBlock: (c) => moveBlock(exercises(c), c.from as number, c.to as number),
  removeSet: (c) => removeSet(exercise(c), c.setId as string),
  removeExercise: (c) => removeExercise(exercises(c), c.id as string),
  swapExercise: (c) => swapExercise(draft(c), c.exerciseId as string, c.choice as ExerciseChoice, mintId, c.equipment as string | null),
  addWarmups: (c) => addWarmups(exercise(c), c.rungs as WarmupRung[], mintId, c.equipment as string | null),
  nextSet: (c) => nextSet(c.sets as SetDraft[], mintId, c.equipment as string | null),
  warmupRungs: (c) => warmupRungs(c.workingKg as number, { barKg: c.barKg as number | null, tier: tier(c.input as StepInput) }),
  restFor: (c) => restFor(c.kind as 'sets' | 'units', c.set as SetDraft, exercise(c), c.defaults as RestDefaults),
  remainingMs: (c) => remainingMs(timer(c)!, now(c)),
  pause: (c) => pause(timer(c), now(c)),
  resume: (c) => resume(timer(c), now(c)),
  adjust: (c) => adjust(timer(c), c.seconds as number, now(c)),
  holdElapsed: (c) => elapsedSeconds(c.timer as HoldTimerState | null, now(c)),
}

const files = ['session-edit.json', 'warmups.json', 'rest-duration.json']

describe.each(files)('contract/%s', (file) => {
  for (const [key, cases] of Object.entries(read(file))) {
    it.each(cases)(`${key}: $name`, (c) => {
      // Given
      minted = 0

      // When / Then
      expect(run[key]!(c)).toEqual(c.expected)
    })
  }
})

it('should_haveARunner_when_aCaseGroupExists', () => {
  // Given / When / Then
  expect(Object.keys(run).sort()).toEqual(files.flatMap((file) => Object.keys(read(file))).sort())
})
