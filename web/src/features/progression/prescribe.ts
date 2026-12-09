import type { MirroredRow } from '../../db/schema'
import { parseExercise } from '../exercise/catalogue'
import { parseRack, unreadKinds } from '../equipment/model'
import { baseWeight, historyFor, missStreak, pyramidMissStreak, type HistoryEntry } from './history'
import { double, linear, ruleFor, time, type RoutineEntry } from './rules'
import { stepDown, stepDownOne, stepUp, type StepInput, type StepResult } from './step'
import type { WeightUnit } from '../units/units'
import type { Evidence, Prescription, Reason } from './types'
import { judge, judgePyramid } from './verdict'

export type PrescriptionContext = { routineId: string; routineEntries: RoutineEntry[]; placeId: string | null;
  sessions: MirroredRow[]; places: MirroredRow[]; exercises: MirroredRow[];
  /** The account's display unit, supplied by the caller; this module never reads storage. */
  unit: WeightUnit }
const none = (reason: Reason = { code: 'NO_RULE' }): Prescription =>
  ({ rule: 'NONE', weightKg: null, setWeightsKg: null, reps: null, durationSeconds: null, reason, evidence: null })

function pyramidBase(entry: HistoryEntry, count: number, bodyweight: boolean): number[] | null {
  const weights = entry.countedSets.slice(0, count).map((set) => set.weightKg)
  return weights.length === count && !weights.some((weight) => weight == null || (!bodyweight && weight <= 0))
    ? weights as number[]
    : null
}

function compute(entry: RoutineEntry, context: PrescriptionContext): Prescription {
  const selected = ruleFor(entry)
  if (selected.rule === 'NONE') return none()
  const exerciseId = entry.exerciseId as string
  if (context.routineEntries.filter((item) => item.exerciseId === exerciseId).length > 1) return none({ code: 'REPEATED_EXERCISE' })
  const history = historyFor(context.sessions, context.routineId, exerciseId)
  if (history.repeated) return none({ code: 'REPEATED_EXERCISE' })
  const latest = history.entries[0]
  const template = selected.rule === 'LINEAR' ? selected.reps! : selected.rule === 'DOUBLE' ? selected.lo! : null
  if (!latest) return { rule: selected.rule, weightKg: null, setWeightsKg: null, reps: template,
    durationSeconds: selected.rule === 'TIME' ? selected.durationSeconds! : null,
    reason: { code: 'FIRST_TIME' }, evidence: null }

  const placeRow = context.placeId == null ? null : context.places.find((row) => row.id === context.placeId)
  const exerciseRow = context.exercises.find((row) => row.id === exerciseId)
  const equipment = exerciseRow == null ? null : parseExercise(exerciseRow)?.equipment ?? null
  const stepInput = (baseKg: number): StepInput => ({ baseKg,
    bodyweight: entry.bodyweight === true,
    perSide: latest.perSide,
    equipment, exerciseId, unit: context.unit,
    place: placeRow == null ? null : { id: placeRow.id, name: typeof placeRow.data.name === 'string' ? placeRow.data.name : 'this place',
      rack: placeRow.data.mode === 'DESCRIBED' ? parseRack(placeRow.data.equipment) : null,
      unreadKinds: unreadKinds(placeRow.data.equipment) }, sessions: context.sessions })
  if (selected.rule === 'PYRAMID') {
    const baseWeightsKg = pyramidBase(latest, selected.setReps!.length, entry.bodyweight === true)
    if (entry.bodyweight === true && baseWeightsKg?.every((weight) => weight === 0)) return none()
    if (baseWeightsKg == null) {
      // No full per-set base: loads come from last values. A short session is still a miss, not "first time".
      const verdict = judgePyramid(latest)
      const reason: Reason = verdict.kind === 'MISS' && verdict.cause.type === 'SHORT_SETS'
        ? { code: 'HOLD_MISS', cause: verdict.cause, streak: 0 } : { code: 'FIRST_TIME' }
      return { rule: 'PYRAMID', weightKg: null, setWeightsKg: null, reps: null, durationSeconds: null, reason, evidence: null }
    }
    const verdict = judgePyramid(latest)
    const streak = pyramidMissStreak(history.entries, baseWeightsKg)
    const steps = verdict.kind === 'HIT'
      ? baseWeightsKg.map((weight) => stepUp(stepInput(weight)))
      : verdict.kind === 'MISS' && streak >= 3
        ? baseWeightsKg.map((weight) => stepDownOne(stepInput(weight)))
        : []
    let setWeightsKg = baseWeightsKg
    let reason: Reason
    if (verdict.kind === 'HIT') {
      const top = steps.find((step) => step.kind === 'TOP_OF_RACK')
      if (top?.kind === 'TOP_OF_RACK') reason = { code: 'TOP_OF_RACK', placeName: top.placeName }
      else if (steps.every((step): step is Extract<StepResult, { kind: 'STEP' }> => step.kind === 'STEP')) {
        setWeightsKg = steps.map((step) => step.weightKg)
        reason = { code: 'PYRAMID_UP', fromKg: baseWeightsKg, toKg: setWeightsKg, reps: latest.targetSetReps!, date: latest.performedOn, source: steps[0]!.source }
      } else reason = { code: 'UNJUDGED' }
    } else if (verdict.kind === 'MISS' && streak >= 3) {
      if (steps.every((step): step is Extract<StepResult, { kind: 'STEP' }> => step.kind === 'STEP')) {
        setWeightsKg = steps.map((step) => step.weightKg)
        reason = { code: 'PYRAMID_DELOAD', fromKg: baseWeightsKg, toKg: setWeightsKg, source: steps[0]!.source }
      } else reason = { code: 'HOLD_MISS', cause: verdict.cause, streak, atFloor: true }
    } else if (verdict.kind === 'MISS') reason = { code: 'HOLD_MISS', cause: verdict.cause, streak }
    else reason = { code: 'UNJUDGED' }
    const evidence: Evidence = { lastSessionDate: latest.performedOn, countedSets: latest.countedSets,
      stepSource: 'source' in reason ? reason.source : null, missStreak: streak }
    return { rule: 'PYRAMID', weightKg: null, setWeightsKg, reps: null, durationSeconds: null, reason, evidence }
  }
  const base = baseWeight(history.entries)
  if (selected.rule !== 'TIME' && base.kind === 'MIXED') return none({ code: 'MIXED_WEIGHTS' })
  const verdict = judge(selected.rule, latest)
  const streakBase = selected.rule === 'TIME' ? latest.targetDurationSeconds : base.kind === 'BASE' ? base.weightKg : null
  const streak = streakBase == null ? 0 : missStreak(selected.rule, history.entries, streakBase)
  const scalarStepInput = stepInput(base.kind === 'BASE' ? base.weightKg : 0)
  if (base.kind === 'BASE') scalarStepInput.perSide = base.from.perSide
  let decision: ReturnType<typeof linear>
  if (selected.rule === 'TIME') decision = time(entry.kind === 'CARDIO' ? 'CARDIO' : 'HOLD', latest, verdict, streak, selected.durationSeconds!)
  else if (base.kind !== 'BASE') {
    const noStep = (): StepResult => ({ kind: 'FLOOR', source: { tier: 'DEFAULT', equipment } })
    const reps = selected.rule === 'DOUBLE'
      ? double(0, selected.lo!, selected.hi!, latest, verdict, 0, noStep, noStep).reps
      : template
    decision = { weightKg: null, reps, durationSeconds: null, reason: { code: 'FIRST_TIME' } }
  }
  else if (entry.bodyweight === true && base.weightKg === 0 && selected.rule === 'LINEAR') return none()
  else if (selected.rule === 'LINEAR') decision = linear(base.weightKg, selected.reps!, latest, verdict, streak,
    () => stepUp(scalarStepInput), () => stepDown(scalarStepInput))
  else decision = double(base.weightKg, selected.lo!, selected.hi!, latest, verdict, streak,
    () => stepUp(scalarStepInput), () => stepDown(scalarStepInput))
  if (entry.bodyweight === true && decision.weightKg === 0) decision = { ...decision, weightKg: null }
  const evidence: Evidence = { lastSessionDate: latest.performedOn, countedSets: latest.countedSets,
    stepSource: 'source' in decision.reason ? decision.reason.source : null, missStreak: streak }
  return { rule: selected.rule, setWeightsKg: null, ...decision, evidence }
}

export function prescribe(entry: RoutineEntry, context: PrescriptionContext): Prescription {
  try { return compute(entry, context) }
  catch (error) { console.warn('Progression prescription unavailable', error); return none() }
}
