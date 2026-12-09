import { z } from 'zod'
import type { MirroredRow } from '../../db/schema'
import { splitTargetReps } from '../session/compose'
import { judge, judgePyramid } from './verdict'


const nullableNumber = z.number().finite().nullish().transform((v) => v ?? null)
const setSchema = z.object({ setType: z.string().nullish(), reps: nullableNumber, weightKg: nullableNumber,
  durationSeconds: nullableNumber, perSide: z.boolean().nullish(), completed: z.boolean().nullish() })
const entrySchema = z.object({ exerciseId: z.string().nullish(), targetSets: nullableNumber,
  targetReps: nullableNumber, targetDurationSeconds: nullableNumber, bodyweight: z.boolean().nullish(),
  targetSetReps: z.array(z.string()).nullish(),
  sets: z.array(setSchema).nullish() })
const sessionSchema = z.object({ status: z.string(), routineId: z.string().nullish(),
  performedOn: z.string().regex(/^\d{4}-\d{2}-\d{2}$/).refine((value) => {
    const d = new Date(value + 'T00:00:00Z')
    return !Number.isNaN(d.getTime()) && d.toISOString().slice(0, 10) === value
  }), exercises: z.array(entrySchema) })

export type CountedSet = { reps: number | null; weightKg: number | null; durationSeconds: number | null; completed: boolean }
export type HistoryEntry = { sessionId: string; performedOn: string; targetSets: number | null;
  targetReps: number | null; targetSetReps: number[] | null; targetDurationSeconds: number | null; perSide: boolean; bodyweight: boolean;
  countedSets: CountedSet[] }

export function historyFor(sessions: MirroredRow[], routineId: string, exerciseId: string): { entries: HistoryEntry[]; repeated: boolean } {
  const candidates = sessions.flatMap((row) => {
    const parsed = sessionSchema.safeParse(row.data)
    if (!parsed.success || parsed.data.status !== 'COMPLETED') return []
    const matches = parsed.data.exercises.filter((entry) => entry.exerciseId === exerciseId)
    if (matches.length === 0) return []
    return [{ row, session: parsed.data, matches }]
  }).sort((a, b) => b.session.performedOn.localeCompare(a.session.performedOn) || b.row.id.localeCompare(a.row.id))
  const routine = candidates.filter((candidate) => candidate.session.routineId === routineId)
  const selected = routine.length > 0 ? routine : candidates
  return {
    repeated: (selected[0]?.matches.length ?? 0) > 1,
    entries: selected.flatMap(({ row, session, matches }) => matches.map((entry): HistoryEntry => {
      const countedSets = (entry.sets ?? []).filter((set) => set.setType !== 'WARMUP' && set.setType !== 'DROP')
      const targetSetReps = entry.targetSetReps?.map((target) => splitTargetReps(target).reps) ?? null
      return {
        sessionId: row.id, performedOn: session.performedOn, targetSets: entry.targetSets,
        targetReps: entry.targetReps,
        targetSetReps: targetSetReps != null && targetSetReps.every((reps): reps is number => reps != null)
          ? targetSetReps
          : null,
        targetDurationSeconds: entry.targetDurationSeconds,
        bodyweight: entry.bodyweight === true,
        perSide: countedSets.some((set) => set.perSide === true),
        countedSets: countedSets.map((set) => ({
          reps: set.reps, weightKg: set.weightKg, durationSeconds: set.durationSeconds,
          completed: set.completed === true,
        })),
      }
    })),
  }
}

export function baseWeight(entries: HistoryEntry[]):
  { kind: 'BASE'; weightKg: number; from: HistoryEntry } | { kind: 'MIXED' } | { kind: 'NONE' } {
  const from = entries.find((entry) => entry.countedSets.length > 0)
  if (!from) return { kind: 'NONE' }
  const weights = from.countedSets.map((set) => set.weightKg ?? (from.bodyweight ? 0 : null))
  if (weights.some((kg) => kg == null || (!from.bodyweight && kg <= 0))) return { kind: 'NONE' }
  if (weights.some((kg) => kg !== weights[0])) return { kind: 'MIXED' }
  const weightKg = weights[0]!
  return { kind: 'BASE', weightKg, from }
}

export function missStreak(rule: 'LINEAR' | 'DOUBLE' | 'TIME', entries: HistoryEntry[], baseKg: number): number {
  let misses = 0
  for (const entry of entries) {
    const values = rule === 'TIME'
      ? (entry.targetDurationSeconds != null ? [entry.targetDurationSeconds] : entry.countedSets.map((set) => set.durationSeconds))
      : entry.countedSets.map((set) => set.weightKg)

    // A zero-set miss has no own weight, so it belongs to the last established base.
    if (values.length > 0 && values.some((value) => value != null && value !== baseKg)) break
    const verdict = judge(rule, entry)
    if (verdict.kind === 'HIT') break
    if (verdict.kind === 'MISS') misses += 1
  }
  return misses
}

export function pyramidMissStreak(entries: HistoryEntry[], baseWeightsKg: number[]): number {
  let misses = 0
  for (const entry of entries) {
    const weights = entry.countedSets.slice(0, baseWeightsKg.length).map((set) => set.weightKg)
    if (weights.length > 0 && (weights.length !== baseWeightsKg.length || weights.some((weight, index) => weight == null || weight !== baseWeightsKg[index]))) break
    const verdict = judgePyramid(entry)
    if (verdict.kind === 'HIT') break
    if (verdict.kind === 'MISS') misses += 1
  }
  return misses
}

export function sessionsBefore(sessions: MirroredRow[], performedOn: string, id: string | null): MirroredRow[] {
  return sessions.filter((row) => {
    const date = typeof row.data.performedOn === 'string' ? row.data.performedOn : ''
    return date < performedOn || (date === performedOn && (id == null || row.id < id))
  })
}

