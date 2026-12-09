import type { components } from '../api/types.js'
import { block, has, labelled, parts, seconds } from './text.js'

type Schemas = components['schemas']

export function formatProgression(r: Schemas['ProgressionResponse']): string {
  const unit = r.unit == null ? '' : ` ${r.unit}`
  const points = r.points ?? []
  const lines = points.map((p) =>
    parts(
      [
        `${p.date ?? 'undated'}: ${p.value ?? '?'}${unit}`,
        has(p.changePercent) ? `change ${p.changePercent}%` : undefined,
        labelled('session', p.sessionId),
      ],
      ', ',
    ),
  )
  const t = r.trend
  return block([
    `Progression ${r.metric ?? ''} for ${r.exerciseName ?? 'exercise'} (exerciseId ${r.exerciseId ?? 'unknown'})`.replace('  ', ' '),
    points.length === 0 ? 'No data points.' : undefined,
    ...lines,
    t == null
      ? undefined
      : parts(
          [
            'Trend',
            labelled('direction', t.direction),
            has(t.totalChange) ? `total change ${t.totalChange}${unit}` : undefined,
            has(t.totalChangePercent) ? `${t.totalChangePercent}%` : undefined,
          ],
          ', ',
        ),
  ])
}

type Producing = NonNullable<Schemas['PersonalRecordResponse']['producingSet']>

function producing(s: Producing): string {
  const load = has(s.weightKg) ? `${s.weightKg} kg${s.perSide === true ? ' per side' : ''}` : undefined
  const lift = has(s.reps) ? parts([`${s.reps}`, load], ' x ') : load
  return parts([lift, seconds(s.durationSeconds), has(s.distanceKm) ? `${s.distanceKm} km` : undefined], ', ')
}

export function formatPersonalRecords(response: Schemas['PersonalRecordsResponse']): string {
  const items = response.items ?? []
  if (items.length === 0) return 'No personal records found.'
  return items
    .map((p) =>
      parts([
        `${p.exerciseName ?? 'exercise'} (exerciseId ${p.exerciseId ?? 'unknown'})`,
        `${p.recordType ?? 'record'} ${p.value ?? '?'}${p.unit == null ? '' : ` ${p.unit}`}`,
        labelled('on', p.achievedOn),
        labelled('session', p.sessionId),
        p.producingSet == null ? undefined : labelled('set', producing(p.producingSet)),
      ]),
    )
    .join('\n')
}

export function formatTrainingSummary(r: Schemas['TrainingSummaryResponse'], defaulted: boolean): string {
  const sessions = r.sessions
  const volume = r.volume
  return block([
    `Training summary ${r.from ?? '?'} to ${r.to ?? '?'} (${r.days ?? '?'} days${defaulted ? ', UTC dates — pass from/to for a local period' : ''})`,
    `Sessions: ${sessions?.completed ?? 0} completed, ${sessions?.perWeek ?? 0} per week, ${sessions?.activeWeeks ?? 0}/${sessions?.totalWeeks ?? 0} active weeks, longest week streak ${sessions?.longestWeekStreak ?? 0}`,
    ...(sessions?.weeks ?? []).map((w) => `${w.weekStart ?? 'undated'}: ${w.sessions ?? 0} sessions`),
    'Hard sets per muscle:',
    ...(volume?.muscles ?? []).map((m) => `${m.muscle ?? 'unknown'}: ${m.hardSets ?? 0} hard sets, ${m.setsPerWeek ?? 0} sets per week`),
    `Not trained: ${(volume?.notTrained ?? []).join(', ') || 'none'}`,
    `Unattributed sets: ${volume?.unattributedSets ?? 0}`,
    'Top exercises:',
    ...(r.topExercises ?? []).map((e) => `${e.exerciseName ?? 'exercise'} (exerciseId ${e.exerciseId ?? 'unknown'}): ${e.sessions ?? 0} sessions, ${e.workingSets ?? 0} working sets`),
  ])
}
