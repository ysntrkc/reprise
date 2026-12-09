import { splitTargetReps } from '../session/compose'
import type { HistoryEntry } from './history'
import type { StepResult } from './step'
import type { Prescription, Rule, Verdict } from './types'

export type RoutineEntry = Record<string, unknown>
export function ruleFor(entry: RoutineEntry): { rule: Rule; lo?: number; hi?: number; reps?: number; setReps?: number[]; durationSeconds?: number } {
  if (typeof entry.exerciseId !== 'string' || entry.exerciseId.length === 0 || entry.customName != null) return { rule: 'NONE' }
  if (Array.isArray(entry.targetSetReps)) {
    if (entry.kind !== 'STRENGTH' || entry.targetSetReps.length === 0) return { rule: 'NONE' }
    const setReps = entry.targetSetReps.map((target) => splitTargetReps(typeof target === 'string' ? target : null).reps)
    return setReps.every((reps): reps is number => reps != null) ? { rule: 'PYRAMID', setReps } : { rule: 'NONE' }
  }
  if (entry.kind === 'STRENGTH') {
    const text = typeof entry.targetReps === 'string' ? entry.targetReps : null
    const numeric = splitTargetReps(text)
    if (numeric.reps != null) return { rule: 'LINEAR', reps: numeric.reps }
    const match = /^(\d+)-(\d+)$/.exec(text ?? '')
    if (match) {
      const lo = splitTargetReps(match[1]!).reps
      const hi = splitTargetReps(match[2]!).reps
      if (lo != null && hi != null && lo < hi) return { rule: 'DOUBLE', lo, hi }
    }
  }
  if ((entry.kind === 'HOLD' || entry.kind === 'CARDIO') && typeof entry.targetDurationSeconds === 'number' &&
    Number.isInteger(entry.targetDurationSeconds) && entry.targetDurationSeconds > 0)
    return { rule: 'TIME', durationSeconds: entry.targetDurationSeconds }
  return { rule: 'NONE' }
}

export type Decision = Pick<Prescription, 'weightKg' | 'reps' | 'durationSeconds' | 'reason'>
export function linear(baseKg: number, targetReps: number, latest: HistoryEntry, verdict: Verdict,
  streak: number, up: () => StepResult, down: () => StepResult): Decision {
  if (verdict.kind === 'UNJUDGED') return { weightKg: baseKg, reps: targetReps, durationSeconds: null, reason: { code: 'UNJUDGED' } }
  if (verdict.kind === 'MISS') {
    if (streak >= 3) {
      const step = down()
      if (step.kind === 'STEP') return { weightKg: step.weightKg, reps: targetReps, durationSeconds: null,
        reason: { code: 'DELOAD', from: baseKg, to: step.weightKg, unit: 'kg', source: step.source } }
      return { weightKg: baseKg, reps: targetReps, durationSeconds: null,
        reason: { code: 'HOLD_MISS', cause: verdict.cause, streak, atFloor: true } }
    }
    return { weightKg: baseKg, reps: targetReps, durationSeconds: null, reason: { code: 'HOLD_MISS', cause: verdict.cause, streak } }
  }
  const step = up()
  if (step.kind === 'TOP_OF_RACK') return { weightKg: baseKg, reps: targetReps, durationSeconds: null,
    reason: { code: 'TOP_OF_RACK', placeName: step.placeName } }
  if (step.kind === 'STEP') return { weightKg: step.weightKg, reps: targetReps, durationSeconds: null,
    reason: { code: 'LINEAR_UP', fromKg: baseKg, toKg: step.weightKg,
      reps: latest.countedSets.reduce((sum, set) => sum + (set.reps ?? 0), 0), date: latest.performedOn, source: step.source } }
  return { weightKg: baseKg, reps: targetReps, durationSeconds: null, reason: { code: 'UNJUDGED' } }
}

export function double(baseKg: number, lo: number, hi: number, latest: HistoryEntry, verdict: Verdict,
  streak: number, up: () => StepResult, down: () => StepResult): Decision {
  if (verdict.kind === 'UNJUDGED') return { weightKg: baseKg, reps: lo, durationSeconds: null, reason: { code: 'UNJUDGED' } }
  if (verdict.kind === 'MISS') {
    if (streak >= 3) {
      const step = down()
      if (step.kind === 'STEP') return { weightKg: step.weightKg, reps: lo, durationSeconds: null,
        reason: { code: 'DELOAD', from: baseKg, to: step.weightKg, unit: 'kg', source: step.source } }
    }
    return { weightKg: baseKg, reps: Math.min(hi, Math.max(lo, latest.targetReps ?? lo)), durationSeconds: null,
      reason: { code: 'HOLD_MISS', cause: verdict.cause, streak, atFloor: streak >= 3 } }
  }
  const lowest = Math.min(...latest.countedSets.map((set) => set.reps ?? 0))
  if (lowest >= hi) {
    if (latest.bodyweight && baseKg === 0) return { weightKg: null, reps: hi, durationSeconds: null, reason: { code: 'TOP_OF_RANGE_BODYWEIGHT' } }
    const step = up()
    if (step.kind === 'TOP_OF_RACK') return { weightKg: baseKg, reps: hi, durationSeconds: null, reason: { code: 'TOP_OF_RACK', placeName: step.placeName } }
    if (step.kind === 'STEP') return { weightKg: step.weightKg, reps: lo, durationSeconds: null,
      reason: { code: 'DOUBLE_WEIGHT_UP', fromKg: baseKg, toKg: step.weightKg, lo, hi, source: step.source } }
    return { weightKg: baseKg, reps: hi, durationSeconds: null, reason: { code: 'UNJUDGED' } }
  }
  const reps = Math.min(hi, Math.max(lo, lowest + 1))
  return { weightKg: baseKg, reps, durationSeconds: null, reason: { code: 'DOUBLE_REPS_UP', from: lowest, to: reps, lo, hi } }
}

export function time(kind: 'HOLD' | 'CARDIO', latest: HistoryEntry, verdict: Verdict, streak: number, templateSeconds: number): Decision {
  const step = kind === 'HOLD' ? 5 : 60
  const base = latest.targetDurationSeconds
  if (base == null) return { weightKg: null, reps: null, durationSeconds: templateSeconds, reason: { code: 'UNJUDGED' } }
  if (verdict.kind === 'HIT') return { weightKg: null, reps: null, durationSeconds: base + step,
    reason: { code: 'TIME_UP', fromSeconds: base, toSeconds: base + step } }
  if (verdict.kind === 'MISS') {
    if (streak >= 3) {
      const lower = Math.floor((base * 0.9) / step) * step
      if (lower > 0 && lower < base) return { weightKg: null, reps: null, durationSeconds: lower,
        reason: { code: 'DELOAD', from: base, to: lower, unit: 's', source: null } }
    }
    return { weightKg: null, reps: null, durationSeconds: base,
      reason: { code: 'HOLD_MISS', cause: verdict.cause, streak, atFloor: streak >= 3 } }
  }
  return { weightKg: null, reps: null, durationSeconds: base, reason: { code: 'UNJUDGED' } }
}
