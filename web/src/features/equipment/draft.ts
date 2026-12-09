import { implementCountFor } from './kinds'
import { MAX_NATIVE_NUMBER, MAX_NATIVE_PLATE_SIZES, isNative, onGrid, type NativeRackEntry, type RackEntry, type WeightUnit } from './model'

/** US plate sizes offered on a new pound barbell; counts start at 0 so a preset never claims ownership. */
const LB_BARBELL_PLATES = [45, 35, 25, 10, 5, 2.5]

/**
 * A brand-new entry for the rack editor. Kilograms keep the legacy wire form (older clients can
 * still read it); pounds are native. A pound loadable handle has no preset: its weight is required.
 */
export function newEntryFor(kind: string, unit: WeightUnit): RackEntry {
  const implementCount = implementCountFor(kind) ?? 1
  const common = { kind, implementCount, additions: [], exclusions: [] }
  if (unit === 'kg') {
    return { ...common, mode: 'PLENTIFUL', baseKg: 0, stepKg: null, minKg: null, maxKg: null, plates: [] }
  }
  const native: NativeRackEntry = { ...common, unit, mode: 'PLENTIFUL', base: 0, step: null, min: null, max: null, plates: [] }
  if (kind === 'BARBELL') return { ...native, mode: 'COUNT', base: 45, plates: LB_BARBELL_PLATES.map((size) => ({ size, count: 0 })) }
  if (kind === 'FIXED_DUMBBELL') return { ...native, mode: 'RANGE', step: 5 }
  if (kind === 'LOADABLE_DUMBBELL') return { ...native, mode: 'COUNT' }
  return native
}

export type EntryErrors = Partial<Record<'base' | 'step' | 'min' | 'max' | 'plates', string>>

const LOAD_GRID = 'Pound loads go in 0.1 lb steps.'
const PLATE_GRID = 'Pound plate sizes go in 0.05 lb steps.'

function loadError(value: number | null, { positive = false, lb }: { positive?: boolean; lb: boolean }): string | undefined {
  if (value == null) return undefined
  if (value > MAX_NATIVE_NUMBER) return `Use ${MAX_NATIVE_NUMBER} or less.`
  if (positive ? value <= 0 : value < 0) return positive ? 'Use more than 0.' : 'Use 0 or more.'
  return lb && !onGrid(value, 10) ? LOAD_GRID : undefined
}

function plateError(entry: NativeRackEntry): string | undefined {
  const { plates } = entry
  if (plates.length > MAX_NATIVE_PLATE_SIZES) return `At most ${MAX_NATIVE_PLATE_SIZES} plate sizes.`
  if (plates.some((p) => !Number.isInteger(p.count) || p.count < 0 || p.count > 100)) return 'Counts go from 0 to 100.'
  if (new Set(plates.map((p) => p.size)).size !== plates.length) return 'Each plate size once.'
  const sizeErrors = plates.map((p) => loadError(p.size, { positive: true, lb: false }) ?? (entry.unit === 'lb' && !onGrid(p.size, 5) ? PLATE_GRID : undefined))
  return sizeErrors.find((message) => message !== undefined)
}

/**
 * What the model would refuse to read, found before it is queued — not by dropping a just-saved
 * entry on the next parse. Native entries only: legacy entries keep their existing limits.
 */
export function validateEntry(entry: RackEntry): EntryErrors {
  if (!isNative(entry)) return {}
  const lb = entry.unit === 'lb'
  const found: EntryErrors = {
    base: loadError(entry.base, { lb }),
    step: loadError(entry.step, { positive: true, lb }),
    min: loadError(entry.min, { lb }),
    max: loadError(entry.max, { positive: true, lb }),
    plates: plateError(entry),
  }
  if (entry.kind === 'LOADABLE_DUMBBELL' && entry.mode !== 'RANGE' && entry.base <= 0) found.base ??= 'Enter the handle weight.'
  return Object.fromEntries(Object.entries(found).filter(([, message]) => message !== undefined))
}
