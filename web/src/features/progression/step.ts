import type { MirroredRow } from '../../db/schema'
import { observeLadder } from '../equipment/inference'
import { selectEntry } from '../equipment/kinds'
import { kgOfSub, subsFor, valueOfSub } from '../equipment/ladder'
import { inSessionDomain } from '../equipment/storable'
import { isNative, unitOf, type RackEntry } from '../equipment/model'
import { LB_PER_KG, fromLbHundredths, type WeightUnit } from '../units/units'
import type { StepSource } from './types'

/** `unit` is the account's display unit, passed in by the caller: this module reads no storage or hook. */
export type StepInput = { baseKg: number; bodyweight: boolean; perSide: boolean; equipment: string | null; unit: WeightUnit;
  place: { id: string; name: string; rack: RackEntry[] | null; unreadKinds?: string[] } | null; exerciseId: string; sessions: MirroredRow[] }
export type StepResult = { kind: 'STEP'; weightKg: number; source: StepSource }
  | { kind: 'TOP_OF_RACK'; placeName: string } | { kind: 'FLOOR'; source: StepSource }
const grams = (kg: number): number => Math.round(kg * 1000)
const storedKg = (g: number): number => Math.round(g / 10) / 100
const defaultGrams = (equipment: string | null): number => {
  switch (equipment?.toLowerCase()) {
    case 'dumbbell': return 2000
    case 'kettlebells': return 4000
    case 'cable': case 'machine': return 5000
    default: return 2500
  }
}

/** Equipment that gets a pound default on a pound account; everything else keeps its metric default. */
const LB_DEFAULT_HUNDREDTHS = 500
const hasLbDefault = (equipment: string | null): boolean => ['barbell', 'dumbbell'].includes(equipment?.toLowerCase() ?? '')

/** A step in a grid of integer sub-units: grams for kilograms, hundredths of a pound for pounds. */
type Grid = { unit: WeightUnit; jump: number; toSub: (kg: number) => number; toKg: (sub: number) => number }
const KG_GRID = (jump: number): Grid => ({ unit: 'kg', jump, toSub: grams, toKg: storedKg })
// A stored kg maps to the display grid (0.1 lb) first, so 61.23 kg is 135.0 lb and the load is stepped as a whole.
const LB_GRID: Grid = { unit: 'lb', jump: LB_DEFAULT_HUNDREDTHS,
  toSub: (kg) => Math.round(kg * LB_PER_KG * 10) * 10, toKg: fromLbHundredths }

const kgOf = (value: number, unit: WeightUnit): number => (unit === 'lb' ? value / LB_PER_KG : value)

function filtered(sessions: MirroredRow[], perSide: boolean): MirroredRow[] {
  return sessions
    .filter((row) => typeof row.data === 'object' && row.data !== null && !Array.isArray(row.data) && row.data.status === 'COMPLETED')
    .map((row) => ({ ...row, data: { ...row.data,
      exercises: (Array.isArray(row.data.exercises) ? row.data.exercises : []).flatMap((raw) => {
        if (typeof raw !== 'object' || raw === null) return []
        const exercise = raw as Record<string, unknown>
        const sets = Array.isArray(exercise.sets) ? exercise.sets : []
        return [{ ...exercise, sets: sets.filter((set) => typeof set === 'object' && set !== null &&
          (set as Record<string, unknown>).setType !== 'DROP' &&
          ((set as Record<string, unknown>).perSide === true) === perSide) }]
      }),
    } }))
}

export type Tier = { source: StepSource; grid: Grid | null
  rack: { subs: number[]; unit: WeightUnit; native: boolean } | null }
/** The rack source, naming the chosen rung in the rack's own unit when the rack is native. */
const rackSource = (resolved: Tier, sub: number): StepSource =>
  !resolved.rack?.native ? resolved.source
    : { ...(resolved.source as { tier: 'RACK'; placeName: string }), rung: { value: valueOfSub(sub, resolved.rack.unit), unit: resolved.rack.unit } }

function rackTier(input: StepInput): Tier | null {
  if (input.place == null) return null
  const entry = selectEntry(input.place.rack ?? [], input.equipment, input.place.unreadKinds)
  if (entry == null) return null
  // PLENTIFUL is the only unbounded mode. Begin at the higher of the current load and
  // rack base; allow one rung plus every explicit exclusion, so exclusions cannot make
  // a reachable next rung look like TOP_OF_RACK. COUNT/RANGE ignore this ceiling.
  const unit = unitOf(entry)
  const stride = kgOf(isNative(entry) ? entry.step ?? 0 : entry.stepKg ?? 0, unit) || defaultGrams(input.equipment) / 1000
  const base = isNative(entry) ? kgOf(entry.base, unit) : entry.baseKg
  // A dumbbell weight logged as a total is a pair of the rack's rungs: step that pair, not one bell.
  const hands = input.equipment?.toLowerCase() === 'dumbbell' && !input.perSide ? 2 : 1
  // A native rung is the converted whole load, which can sit a hair above the unit-free ceiling: pad it.
  const ceilingKg = Math.max(input.baseKg / hands, base) + (entry.exclusions.length + 1) * stride + (isNative(entry) ? 0.05 : 0)
  // Rungs stay bare sub-units: a maximum RANGE rack is a million of them, and objects cost ~60 MB.
  const { subs } = subsFor(entry, ceilingKg)
  if (subs.length === 0) return null
  return { source: { tier: 'RACK', placeName: input.place.name }, grid: null,
    rack: { subs: hands === 1 ? subs : subs.map((sub) => sub * hands), unit, native: isNative(entry) } }
}

export function tier(input: StepInput): Tier {
  if (!input.bodyweight && input.place != null) {
    const rack = rackTier(input)
    if (rack != null) return rack
    const observed = observeLadder(filtered(input.sessions, input.perSide), input.place.id, { exerciseId: input.exerciseId })
    if (observed?.smallestJumpKg != null && observed.smallestJumpKg > 0) {
      const jumpGrams = grams(observed.smallestJumpKg)
      // A one-off gap in history (60 → 80 kg) is not an increment. The bound is the metric default,
      // never the display-unit default: a pound account must not shrink what counts as an outlier.
      if (jumpGrams >= 10 && jumpGrams <= 2 * defaultGrams(input.equipment))
        return { source: { tier: 'LEARNED', sessions: observed.sessions }, rack: null, grid: KG_GRID(jumpGrams) }
    }
  }
  if (input.unit === 'lb' && hasLbDefault(input.equipment))
    return { source: { tier: 'DEFAULT', equipment: input.equipment, unit: 'lb' }, rack: null, grid: LB_GRID }
  return { source: { tier: 'DEFAULT', equipment: input.equipment }, rack: null, grid: KG_GRID(defaultGrams(input.equipment)) }
}

export function stepUp(input: StepInput): StepResult {
  const resolved = tier(input)
  if (resolved.rack != null) {
    const storedBase = storedKg(grams(input.baseKg))
    const { subs, unit } = resolved.rack
    const rungKg = (sub: number): number => storedKg(grams(kgOfSub(sub, unit)))
    const next = subs.find((sub) => rungKg(sub) > storedBase)
    // A legal rack can reach past numeric(6,2): the physical top is not a storable target, so hold.
    return next == null || !inSessionDomain(kgOfSub(next, unit)) ? { kind: 'TOP_OF_RACK', placeName: input.place!.name }
      : { kind: 'STEP', weightKg: rungKg(next), source: rackSource(resolved, next) }
  }
  // The next target is the whole load in the grid's own unit plus one step, converted once.
  const { toSub, toKg, jump } = resolved.grid!
  const target = toKg(toSub(input.baseKg) + jump)
  // No hardware top here, only the storage limit: FLOOR is the existing "no step" answer, so the caller holds.
  return inSessionDomain(target) ? { kind: 'STEP', weightKg: target, source: resolved.source } : { kind: 'FLOOR', source: resolved.source }
}

/** Pyramid deloads move one rung; scalar deloads retain their 90% policy below. */
export function stepDownOne(input: StepInput): StepResult {
  const resolved = tier(input)
  if (resolved.rack != null) {
    const storedBase = storedKg(grams(input.baseKg))
    const { subs, unit } = resolved.rack
    for (let i = subs.length - 1; i >= 0; i--) {
      const sub = subs[i]!
      const weightKg = storedKg(grams(kgOfSub(sub, unit)))
      if (weightKg > 0 && weightKg < storedBase && inSessionDomain(weightKg))
        return { kind: 'STEP', weightKg, source: rackSource(resolved, sub) }
    }
    return { kind: 'FLOOR', source: resolved.source }
  }
  const { toSub, toKg, jump } = resolved.grid!
  const weightKg = toKg(toSub(input.baseKg) - jump)
  return weightKg > 0 && weightKg < input.baseKg && inSessionDomain(weightKg)
    ? { kind: 'STEP', weightKg, source: resolved.source }
    : { kind: 'FLOOR', source: resolved.source }
}

export function stepDown(input: StepInput): StepResult {
  const resolved = tier(input)
  const base = grams(input.baseKg)
  const target = Math.floor(base * 0.9)
  if (resolved.rack != null) {
    const storedBase = storedKg(base)
    const { subs, unit } = resolved.rack
    let rung: number | undefined
    for (let i = subs.length - 1; i >= 0 && rung === undefined; i--) {
      const kg = kgOfSub(subs[i]!, unit)
      if (grams(kg) <= target && storedKg(grams(kg)) < storedBase) rung = subs[i]
    }
    return rung == null ? { kind: 'FLOOR', source: resolved.source }
      : { kind: 'STEP', weightKg: storedKg(grams(kgOfSub(rung, unit))), source: rackSource(resolved, rung) }
  }
  const { toSub, toKg, jump } = resolved.grid!
  const current = toSub(input.baseKg)
  const candidate = Math.floor(Math.floor(current * 0.9) / jump) * jump
  const down = candidate >= current ? current - jump : candidate
  return down <= 0 ? { kind: 'FLOOR', source: resolved.source } : { kind: 'STEP', weightKg: toKg(down), source: resolved.source }
}
