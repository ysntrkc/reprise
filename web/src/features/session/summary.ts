import { sessionDurationSeconds, sessionTotals } from './history'
import { exerciseSets, poolFor, recordsForSet, sessionStart } from './records'
import { RECORD_ORDER } from '../stats/metrics'
import { formatSignedValue } from '../stats/format'
import type { WeightUnit } from '../units/units'
import type { SessionDraft, SetDraft } from './types'

const working = (sets: SetDraft[]) => sets.filter((s) => s.completed && s.setType !== 'WARMUP')

export function previousSessionFor(session: SessionDraft, history: SessionDraft[]): SessionDraft | null {
  if (session.routineId == null) return null
  return history.filter((s) => s.status === 'COMPLETED' && s.routineId === session.routineId && sessionStart(s) < sessionStart(session))
    .sort((a, b) => sessionStart(b) - sessionStart(a))[0] ?? null
}

export function bestWorkingSet(session: SessionDraft, exerciseId: string): SetDraft | null {
  return working(exerciseSets(session, exerciseId)).sort((a, b) =>
    (b.weightKg ?? -Infinity) - (a.weightKg ?? -Infinity)
    || (b.reps ?? -Infinity) - (a.reps ?? -Infinity)
    || (b.durationSeconds ?? -Infinity) - (a.durationSeconds ?? -Infinity))[0] ?? null
}

function volume(sets: SetDraft[]): number | null {
  const eligible = working(sets).filter((s) => s.weightKg != null && s.reps != null)
  return eligible.length === 0 ? null : Math.round(eligible.reduce((sum, s) =>
    sum + Math.max(0, s.weightKg!) * s.reps! * (s.perSide ? 2 : 1), 0) * 100) / 100
}

function change(current: SetDraft, previous: SetDraft | null, unit: WeightUnit): string {
  if (previous == null) return 'New today'
  for (const [key, suffix] of [['weightKg', 'kg'], ['reps', 'reps'], ['durationSeconds', 's']] as const) {
    const value = key === 'weightKg' ? current[key] ?? 0 : current[key]
    const old = key === 'weightKg' ? previous[key] ?? 0 : previous[key]
    if (value == null || old == null || value === old) continue
    const delta = Math.round((value - old) * 100) / 100
    if (suffix === 's') return `${delta > 0 ? '+' : '−'}${Math.abs(delta)} s`
    return formatSignedValue(delta, suffix, unit)
  }
  return 'Same'
}

export function summarise(session: SessionDraft, history: SessionDraft[], unit: WeightUnit = 'kg') {
  const earlier = history.filter((s) => s.status === 'COMPLETED' && sessionStart(s) < sessionStart(session))
  const exerciseIds = [...new Set(session.exercises.map((e) => e.exerciseId).filter((id): id is string => id != null))]
  const records = exerciseIds.flatMap((exerciseId) => {
    const sets = exerciseSets(session, exerciseId)
    const pool = poolFor(earlier, session, exerciseId, 0)
    const hits = sets.flatMap((set) => recordsForSet(set, exerciseId, pool))
    const total = volume(sets)
    const previousVolumes = earlier.map((s) => volume(exerciseSets(s, exerciseId))).filter((v): v is number => v != null)
    if (total != null && previousVolumes.length > 0 && previousVolumes.every((v) => total > v)) {
      hits.push({ type: 'MAX_VOLUME', value: total, previous: Math.max(...previousVolumes) })
    }
    const type = RECORD_ORDER.find((type) => hits.some((hit) => hit.type === type))
    const best = hits.filter((hit) => hit.type === type).sort((a, b) => b.value - a.value)[0]
    if (best == null) return []
    return [{ ...best, exerciseId,
      also: RECORD_ORDER.filter((other) => other !== best.type && hits.some((hit) => hit.type === other)) }]
  })
  const previous = previousSessionFor(session, earlier)
  const totals = sessionTotals(session)
  return {
    previousPerformedOn: previous?.performedOn ?? null,
    durationSeconds: sessionDurationSeconds(session), workingSets: totals.sets, volumeKg: totals.tonnageKg, records,
    versusLast: session.routineId == null ? null : exerciseIds.flatMap((exerciseId) => {
      const best = bestWorkingSet(session, exerciseId)
      return best == null ? [] : [{ exerciseId, best, change: change(best, previous == null ? null : bestWorkingSet(previous, exerciseId), unit) }]
    }),
  }
}
