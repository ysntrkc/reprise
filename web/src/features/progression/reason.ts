import { formatWeight, toDisplay, type WeightUnit } from '../units/units'
import type { MissCause, Reason, StepSource } from './types'

export function formatStepSource(source: StepSource): string {
  switch (source.tier) {
    case 'RACK': return source.rung == null ? `loadable at ${source.placeName}` : `Next rung on this rack: ${source.rung.value} ${source.rung.unit}`
    case 'LEARNED': return `learned from ${source.sessions} sessions here`
    case 'DEFAULT': return source.unit === 'lb'
      ? `Usual 5 lb step for ${source.equipment ?? 'this exercise'}, from your display unit.`
      : `usual step for ${source.equipment ?? 'this exercise'}`
    default: { const impossible: never = source; return impossible }
  }
}

function missed(cause: MissCause): string {
  switch (cause.type) {
    case 'ZERO_SETS': return 'no working sets completed'
    case 'UNCOMPLETED': return `set ${cause.setNumber} was not completed`
    case 'SHORT_SETS': return `${cause.completed} of ${cause.target} sets completed`
    case 'REPS_BELOW': return `set ${cause.setNumber}: ${cause.reps ?? 'no numeric reps'} below ${cause.target}`
    case 'DURATION_BELOW': return `set ${cause.setNumber}: ${cause.seconds ?? 'no duration'} s below ${cause.target} s`
    default: { const impossible: never = cause; return impossible }
  }
}

const deltaKg = (from: number, to: number): number => (Math.round(to * 1000) - Math.round(from * 1000)) / 1000
const formatDate = (value: string): string => {
  const [year, month, date] = value.split('-').map(Number)
  const monthName = new Date(Date.UTC(year!, month! - 1, date)).toLocaleDateString('en-US', { month: 'short', timeZone: 'UTC' })
  return `${date} ${monthName}`
}

export function formatReason(reason: Reason, unit: WeightUnit = 'kg'): string {
  switch (reason.code) {
    case 'LINEAR_UP': {
      return `${formatWeight(deltaKg(reason.fromKg, reason.toKg), unit, { signed: true })} — all ${reason.reps} reps at ${formatWeight(reason.fromKg, unit)} on ${formatDate(reason.date)}`
    }
    case 'PYRAMID_UP': {
      const deltas = reason.fromKg.map((from, index) => deltaKg(from, reason.toKg[index]!))
      const action = deltas.every((delta) => toDisplay(delta, unit) === toDisplay(deltas[0]!, unit))
        ? `${formatWeight(deltas[0]!, unit, { signed: true })} each set`
        : 'Up one step each set'
      return `${action} — hit ${reason.reps.join(' / ')} on ${formatDate(reason.date)}`
    }
    case 'DOUBLE_REPS_UP': return `${reason.to} reps — within ${reason.lo}–${reason.hi}`
    case 'DOUBLE_WEIGHT_UP': return `${formatWeight(deltaKg(reason.fromKg, reason.toKg), unit, { signed: true })} — reached ${reason.hi} reps; reset to ${reason.lo}`
    case 'TIME_UP': return `+${reason.toSeconds - reason.fromSeconds} s — completed the time target`
    case 'HOLD_MISS': return reason.atFloor ? `Hold — already at the lightest; ${missed(reason.cause)}` : `Hold — ${missed(reason.cause)}`
    case 'DELOAD': return `Deload from ${reason.unit === 'kg' ? toDisplay(reason.from, unit) : reason.from} to ${reason.unit === 'kg' ? toDisplay(reason.to, unit) : reason.to} ${reason.unit === 'kg' ? unit : reason.unit} after three misses`
    case 'PYRAMID_DELOAD': return 'Deload every set one step after three misses'
    case 'TOP_OF_RACK': return `At the top of the described rack at ${reason.placeName}`
    case 'TOP_OF_RANGE_BODYWEIGHT': return 'Top of range — add load or a harder variation'
    case 'UNJUDGED': return 'Held — last session had no numeric target to judge'
    case 'FIRST_TIME': return 'First time — no prior working load'
    case 'MIXED_WEIGHTS': return 'No straight-set prescription — mixed weights last time'
    case 'REPEATED_EXERCISE': return 'No progression — exercise appears more than once'
    case 'NO_RULE': return 'No progression rule for this target'
    default: { const impossible: never = reason; return impossible }
  }
}
