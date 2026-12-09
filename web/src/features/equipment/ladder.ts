import { LB_PER_KG, fromLbHundredths } from '../units/units'
import { isNative, unitOf, type LegacyRackEntry, type NativePlate, type Plate, type RackEntry, type WeightUnit } from './model'
import { storableKg } from './storable'

const toGrams = (kg: number): number => Math.round(kg * 1000)
const toKg = (grams: number): number => grams / 1000

/** Integer sub-units per unit: grams for kilograms, hundredths of a pound for pounds. */
const SUBUNITS: Readonly<Record<WeightUnit, number>> = { kg: 1000, lb: 100 }
export const toSub = (value: number, unit: WeightUnit): number => Math.round(value * SUBUNITS[unit])

/**
 * A COMPLETE load in integer sub-units as the kg the server stores (numeric(6,2)), converted once.
 * Kilograms keep the legacy path (`storableKg` through grams); pounds convert the whole load to kg
 * and round to a hundredth once, never plate by plate or step by step.
 */
export const storableLoadKg = (sub: number, unit: WeightUnit): number =>
  unit === 'kg' ? storableKg(sub / 1000) : fromLbHundredths(sub)

/** The storable kg of a value written in the entry's own unit (an addition, exclusion or typed load). */
export const storableKgIn = (value: number, unit: WeightUnit): number => storableLoadKg(toSub(value, unit), unit)

/** One entry in integer sub-units of its own unit, whichever wire form it came in. */
type Loads = {
  unit: WeightUnit
  mode: RackEntry['mode']
  base: number
  step: number | null
  min: number | null
  max: number | null
  implementCount: number
  plates: { size: number; count: number }[]
  additions: number[]
  exclusions: number[]
}

function loadsOf(entry: RackEntry): Loads {
  const unit = unitOf(entry)
  const sub = (v: number): number => toSub(v, unit)
  const opt = (v: number | null): number | null => (v == null ? null : sub(v))
  const common = { unit, mode: entry.mode, implementCount: entry.implementCount,
    additions: entry.additions.map(sub), exclusions: entry.exclusions.map(sub) }
  return isNative(entry)
    ? { ...common, base: sub(entry.base), step: opt(entry.step), min: opt(entry.min), max: opt(entry.max),
        plates: entry.plates.map((p) => ({ size: sub(p.size), count: p.count })) }
    : { ...common, base: sub(entry.baseKg), step: opt(entry.stepKg), min: opt(entry.minKg), max: opt(entry.maxKg),
        plates: entry.plates.map((p) => ({ size: sub(p.sizeKg), count: p.count })) }
}

/**
 * How many of each plate can go on ONE END of ONE implement.
 *
 * Two halvings, and both are load-bearing. Screen 09 labels its plate steppers "total, both
 * handles", so the stored count is the inventory for the whole pair: dividing by `implementCount`
 * gives what one handle gets. A handle then loads symmetrically, so dividing again by two gives
 * one end. For a barbell `implementCount` is 1 and only the second halving applies.
 *
 * This is why the smallest achievable step is TWICE the smallest plate, never the plate itself —
 * "Plates load both ends, so a 1 kg jump is never symmetrical."
 *
 * Legacy (kilogram) entries only: the plate calculator's kg tray. Native entries go through
 * `perEnd` below, in their own unit.
 */
export function perEndInventory(entry: LegacyRackEntry): Plate[] {
  const divisor = entry.implementCount * 2
  return entry.plates
    .map((plate) => ({ sizeKg: plate.sizeKg, count: Math.floor(plate.count / divisor) }))
    .filter((plate) => plate.count > 0)
}

const perEnd = (loads: Loads): { size: number; count: number }[] =>
  loads.plates
    .map((plate) => ({ size: plate.size, count: Math.floor(plate.count / (loads.implementCount * 2)) }))
    .filter((plate) => plate.count > 0)

/**
 * Every distinct total loadable on one end, in sub-units, ascending.
 *
 * A naive loop of `for (let n = 1; n <= plate.count; n += 1)` would be a live freeze risk if plate
 * counts were unbounded — the rack editor recomputes this on every keystroke. They are not
 * unbounded: `model.ts` caps a plate's count at 100 at the parse boundary (and a native entry at 12
 * plate sizes), so this function can stay finite by construction and need no defensive cap of its
 * own. (An earlier version capped by the caller's `ceilingKg` instead; that silently truncated
 * legitimate COUNT ladders below their true maximum — see the regression test in `ladder.test.ts`.
 * The bound belongs where the untrusted input enters, not in this arithmetic.)
 */
function subsetSums(plates: { size: number; count: number }[]): number[] {
  const unit = plates.reduce((g, plate) => gcd(g, plate.size), 0)
  const total = plates.reduce((sum, plate) => sum + plate.size * plate.count, 0)
  return unit > 0 && total / unit <= DENSE_CELLS ? denseSums(plates, unit, total / unit) : sparseSums(plates)
}

const gcd = (a: number, b: number): number => (b === 0 ? a : gcd(b, a % b))
/** Largest bitmap (one byte a cell) the exact dense pass will allocate; sparser inventories use sets. */
const DENSE_CELLS = 8_000_000

/**
 * Exact bounded subset sums as a bitmap over multiples of the sizes' common divisor. One pass per
 * size, tracking the distance back to the nearest reachable sum, so the cost is sizes x span rather
 * than sums x counts (12 sizes x 100 each took ~270 ms the set way).
 */
function denseSums(plates: { size: number; count: number }[], unit: number, span: number): number[] {
  let reach = new Uint8Array(span + 1)
  reach[0] = 1
  const away = new Uint32Array(span + 1)
  for (const { size, count } of plates) {
    const w = size / unit
    const next = new Uint8Array(span + 1)
    for (let s = 0; s <= span; s++) {
      away[s] = reach[s] ? 0 : s >= w && away[s - w]! < count ? away[s - w]! + 1 : count + 1
      next[s] = away[s]! <= count ? 1 : 0
    }
    reach = next
  }
  const out: number[] = []
  for (let s = 0; s <= span; s++) if (reach[s]) out.push(s * unit)
  return out
}

/** Sizes too sparse for a bitmap: the distinct sums themselves, bounded by the inventory's own combinations. */
function sparseSums(plates: { size: number; count: number }[]): number[] {
  let sums = new Set<number>([0])
  for (const plate of plates) {
    const next = new Set(sums)
    for (const sum of sums) {
      for (let n = 1; n <= plate.count; n += 1) next.add(sum + n * plate.size)
    }
    sums = next
  }
  return [...sums].sort((a, b) => a - b)
}

function steppedLadder(from: number, to: number, step: number): number[] {
  if (step <= 0 || to < from) return []
  // Sized once: a push loop doubles its backing store, and a maximum RANGE is a million rungs.
  const out = new Array<number>(Math.floor((to - from) / step) + 1)
  for (let i = 0; i < out.length; i += 1) out[i] = from + i * step
  return out
}

/** The kg ceiling as sub-units of `unit`, rounded down: a rung is wanted only if it sits at or below it. */
const ceilingSub = (ceilingKg: number, unit: WeightUnit): number =>
  unit === 'kg' ? toGrams(ceilingKg) : Math.floor(ceilingKg * LB_PER_KG * 100 + 1e-6)

function rungsOf(loads: Loads, ceilingKg: number): number[] {
  switch (loads.mode) {
    case 'COUNT':
      return subsetSums(perEnd(loads)).map((side) => loads.base + 2 * side)
    case 'RANGE':
      return loads.min == null || loads.max == null || loads.step == null
        ? [] : steppedLadder(loads.min, loads.max, loads.step)
    default:
      // A Plentiful entry with no step has no opinion; `steppedLadder` would refuse a zero stride anyway.
      return loads.step == null ? [] : steppedLadder(loads.base, ceilingSub(ceilingKg, loads.unit), loads.step)
  }
}

/**
 * A rung's stored kg and its figure in the entry's own unit. Native pounds convert each COMPLETE
 * load once; legacy and native kilograms keep their gram value unrounded (what `ladderFor` has
 * always returned) — `chips.ts` quantises.
 */
export const kgOfSub = (sub: number, unit: WeightUnit): number => (unit === 'kg' ? toKg(sub) : storableLoadKg(sub, 'lb'))

export const valueOfSub = (sub: number, unit: WeightUnit): number => sub / SUBUNITS[unit]

/**
 * The positive, non-excluded rungs as ascending sub-units, with no per-rung objects: a maximum
 * RANGE (0..100000 lb at 0.1 lb) is a million rungs, and `ladderFor` needs only numbers.
 */
export function subsFor(entry: RackEntry, ceilingKg: number): { loads: Loads; subs: number[] } {
  const loads = loadsOf(entry)
  // rungsOf is already ascending and unique; only additions can break that, so large ladders skip the resort.
  const generated = rungsOf(loads, ceilingKg)
  const merged = loads.additions.length === 0 ? generated : [...new Set([...generated, ...loads.additions])].sort((a, b) => a - b)
  const excluded = new Set(loads.exclusions)
  const subs = excluded.size === 0 ? merged : merged.filter((v) => !excluded.has(v))
  const first = subs.findIndex((v) => v > 0)
  return { loads, subs: first <= 0 ? (first === 0 ? subs : []) : subs.slice(first) }
}

/**
 * Every weight this entry can reach, ascending and deduplicated.
 *
 * `ceilingKg` bounds the two unbounded modes; it does not clip COUNT or RANGE, which are finite by
 * construction. Callers pass something derived from what the user is actually doing (screen 06
 * passes a little above the observed maximum) rather than a constant, because a ladder is a list to
 * choose from, not a catalogue to scroll.
 *
 * An entry that has not been filled in describes nothing usable, and "nothing usable" must mean NO
 * rungs, never a spurious one — this is what the RANGE mode field the editor's own copy promises
 * ("Reprise just assumes a full rack") depends on. PLENTIFUL and RANGE both need a step to say
 * anything at all about what lies between rungs, so a missing `stepKg` yields `[]` for either mode
 * rather than falling back to a single rung at the base or the minimum; RANGE additionally needs
 * both ends of its own range. This is why `steppedLadder` itself no longer has a single-rung
 * fallback for a non-positive step — the callers below gate on the field being present instead, so
 * there is nothing left for that fallback to paper over.
 *
 * A freshly added, untouched entry (`{mode: 'PLENTIFUL', baseKg: 0, stepKg: null, plates: []}`,
 * screen 09's "Add equipment" default) is exactly this case: no step, so `[]`. Below, the final
 * filter also refuses any non-positive weight outright — a `0 kg` chip is never a real answer, even
 * for a COUNT entry whose base happens to be 0 and which has no plates yet.
 *
 * Pure by contract: no Dexie, no React, no clock. Screen 09 recomputes this on every keystroke.
 */
export function ladderFor(entry: RackEntry, ceilingKg: number): number[] {
  const { loads, subs } = subsFor(entry, ceilingKg)
  return subs.map((sub) => kgOfSub(sub, loads.unit))
}

/** The entry's bar/base weight in its own unit, whichever wire form it came in. */
export const baseOf = (entry: RackEntry): number => (isNative(entry) ? entry.base : entry.baseKg)

/**
 * `perEndInventory` for either wire form, in the entry's OWN unit (`sizeKg` is only the field name
 * `lib/plates.ts` shares with kg; for a pound entry it holds pounds). The same two halvings.
 */
export function perEndPlates(entry: RackEntry): Plate[] {
  const divisor = entry.implementCount * 2
  return entry.plates
    .map((plate) => ({ sizeKg: isNative(entry) ? (plate as NativePlate).size : (plate as Plate).sizeKg, count: Math.floor(plate.count / divisor) }))
    .filter((plate) => plate.count > 0)
}

/**
 * A stored kg load as a figure in `unit`. Kilograms are the stored value. For pounds, the 0.1 lb
 * candidate is used only when it is exactly what that complete load stores as (61.23 kg is 135 lb,
 * never 134.99); otherwise the unrounded conversion keeps a real shortfall visible.
 */
export function kgToUnit(kg: number, unit: WeightUnit): number {
  if (unit === 'kg') return kg
  const candidate = Math.round(kg * LB_PER_KG * 10) / 10
  return storableKgIn(candidate, 'lb') === kg ? candidate : kg * LB_PER_KG
}

/** A figure with its unit to the thousandth: never a rounded-away plate size (1.25 lb, 0.567 kg stay exact), and no float noise. */
export const formatIn = (value: number, unit: WeightUnit): string => `${Math.round(value * 1000) / 1000} ${unit}`

/**
 * The rack's own figure for a stored load, shown beside the account-unit total only when the
 * described rack's unit differs from the account's. Null otherwise.
 */
export function rackFigure(kg: number, rack: RackEntry | null, accountUnit: WeightUnit): string | null {
  if (rack == null || unitOf(rack) === accountUnit) return null
  return formatIn(kgToUnit(kg, unitOf(rack)), unitOf(rack))
}
