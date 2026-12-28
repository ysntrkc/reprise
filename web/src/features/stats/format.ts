import { LB_PER_KG, toDisplay, type WeightUnit } from '../units/units'
import type { ChartPoint } from './geometry'
import type { PersonalRecord, ProducingSet, Trend } from './schema'

const DECIMAL = new Intl.NumberFormat('en-GB', { maximumFractionDigits: 2 })
const PERCENT = new Intl.NumberFormat('en-GB', { maximumFractionDigits: 1 })
const MINUS = '−'

const plural = (count: number, one: string, many: string): string => (count === 1 ? one : many)
const signOf = (value: number): string => (value > 0 ? '+' : value < 0 ? MINUS : '')

export function formatNumber(value: number): string {
  return DECIMAL.format(value)
}

/** `m:ss`, or `h:mm:ss` from an hour. */
export function formatDuration(totalSeconds: number): string {
  const seconds = Math.round(totalSeconds)
  const hours = Math.floor(seconds / 3600)
  const minutes = Math.floor((seconds % 3600) / 60)
  const rest = String(seconds % 60).padStart(2, '0')
  return hours > 0 ? `${hours}:${String(minutes).padStart(2, '0')}:${rest}` : `${minutes}:${rest}`
}

/** Whole-second clocks (rest, hold, workout): `m:ss`, or `h:mm:ss` from an hour. */
export function formatTimerDuration(seconds: number): string {
  return formatDuration(seconds)
}

const estimateFigure = (kg: number, unit: WeightUnit): number =>
  unit === 'kg' ? Math.round(kg * 2) / 2 : Math.round(kg * LB_PER_KG)

/** A one-rep-max estimate carries no more precision than a plate: 0.5 kg, or a whole pound. Display only. */
export function formatEstimate(kg: number, unit: WeightUnit): string {
  return `${DECIMAL.format(estimateFigure(kg, unit))} ${unit}`
}

/** Two estimates as one range, each end rounded as `formatEstimate` rounds; one figure when they meet. */
export function formatEstimateRange(lowKg: number, highKg: number, unit: WeightUnit): string {
  const [low, high] = [estimateFigure(lowKg, unit), estimateFigure(highKg, unit)]
  return low === high ? `${DECIMAL.format(low)} ${unit}` : `${DECIMAL.format(low)}–${DECIMAL.format(high)} ${unit}`
}

/** By the server's `unit`, never guessed from the metric (spec §4.3). */
export function formatValue(value: number, unit: string, weightUnit: WeightUnit = 'kg'): string {
  switch (unit) {
    case 'kg':
      return `${DECIMAL.format(toDisplay(value, weightUnit))} ${weightUnit}`
    case 'km':
      return `${DECIMAL.format(value)} km`
    case 's':
      return formatDuration(value)
    case 'reps':
      return `${DECIMAL.format(value)} ${plural(value, 'rep', 'reps')}`
    default:
      return `${DECIMAL.format(value)} ${unit}`
  }
}

/** Signed, uncoloured: the server offers no interpretation of a change and neither does this. */
export function formatPercent(value: number): string {
  return `${signOf(value)}${PERCENT.format(Math.abs(value))} %`
}

export function formatSignedValue(value: number, unit: string, weightUnit: WeightUnit = 'kg'): string {
  return `${signOf(value)}${formatValue(Math.abs(value), unit, weightUnit)}`
}

export function formatTrend(trend: Trend, unit: string, weightUnit: WeightUnit = 'kg', estimate = false): string {
  const percent = trend.totalChangePercent === null ? '' : ` (${formatPercent(trend.totalChangePercent)})`
  const change = estimate && unit === 'kg'
    ? `${signOf(trend.totalChange)}${formatEstimate(Math.abs(trend.totalChange), weightUnit)}`
    : formatSignedValue(trend.totalChange, unit, weightUnit)
  return `${change}${percent} over range`
}

/** A record's value as the board and the record list show it: estimates rounded, the rest as measured. */
export function formatRecordValue(record: PersonalRecord, weightUnit: WeightUnit): string {
  return record.recordType === 'EST_1RM' && record.unit === 'kg'
    ? formatEstimate(record.value, weightUnit)
    : formatValue(record.value, record.unit, weightUnit)
}

/** The weight as entered — a per-side set is labelled, never doubled (sub-project 9 R3). */
export function formatProducingSet(set: ProducingSet, weightUnit: WeightUnit = 'kg'): string | null {
  const load = set.weightKg === null ? null : `${DECIMAL.format(toDisplay(set.weightKg, weightUnit))} ${weightUnit}${set.perSide ? ' per side' : ''}`
  if (load !== null && set.reps !== null) return `${load} × ${set.reps}`
  if (load !== null) return load
  if (set.reps !== null) return `${set.reps} ${plural(set.reps, 'rep', 'reps')}`
  if (set.durationSeconds != null && set.distanceKm != null) {
    return `${formatValue(set.distanceKm, 'km')} in ${formatDuration(set.durationSeconds)}`
  }
  if (set.durationSeconds !== null) return formatDuration(set.durationSeconds)
  if (set.distanceKm != null) return formatValue(set.distanceKm, 'km')
  return null
}

/** The chart's accessible name; the associated data table is its full textual twin. */
export function chartSummary<Point extends ChartPoint>(
  metricLabel: string,
  points: readonly Point[],
  unit: string,
  noun = 'session',
  weightUnit: WeightUnit = 'kg',
  estimate = false,
): string {
  const first = points[0]
  const last = points.at(-1)
  const pluralNoun = `${noun}s`
  const show = (value: number) => estimate && unit === 'kg'
    ? formatEstimate(value, weightUnit) : formatValue(value, unit, weightUnit)
  if (first === undefined || last === undefined) return `${metricLabel}, no ${pluralNoun}`
  if (points.length === 1) return `${metricLabel}, 1 ${noun}, ${show(first.value)}`
  return `${metricLabel} over ${points.length} ${pluralNoun}, from ${show(first.value)} to ${show(last.value)}`
}

export function unsyncedMessage(count: number): string {
  return count === 1
    ? "1 session on this device isn't synced yet and isn't counted."
    : `${count} sessions on this device aren't synced yet and aren't counted.`
}
