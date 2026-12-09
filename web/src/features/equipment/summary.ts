import { formatWeight, toDisplay, type WeightUnit } from '../units/units'
import { z } from 'zod'
import { kgOfSub, subsFor, valueOfSub } from './ladder'
import { kindName } from './kinds'
import { isNative, type RackEntry } from './model'
import type { MirroredRow } from '../../db/schema'

/**
 * Fix round 1, item 1: same float-kg drift `inference.ts` had (`20.2 - 20.1` is
 * `0.09999999999999787`, not `0.1`), and the same integer-grams fix — this module is display-only,
 * but a card showing a wrong smallest jump is still a wrong answer, just not one that reaches a
 * suggestion.
 */
const toGrams = (kg: number): number => Math.round(kg * 1000)
const toKg = (grams: number): number => grams / 1000

export type KindSummary = {
  kind: string
  smallestJumpKg: number | null
  rangeKg: [number, number] | null
  /** False means "never trained here" — screen 08 renders that as "no barbell seen". */
  seen: boolean
}

const schema = z.object({
  placeId: z.string().nullish(),
  exercises: z.array(z.object({
    exerciseId: z.string().nullish(),
    sets: z.array(z.object({ weightKg: z.number().nullish() })).nullish(),
  })).nullish(),
})

/**
 * What a place has taught the app, per equipment kind — screen 08's "Learned" grid.
 *
 * **This is display, never a chip source.** It lives in its own module precisely so that ruling
 * cannot be quietly undone: a function that returns card copy and represents absence has no shape
 * a suggestion path could accidentally consume. See the 8b design spec §5.1.
 *
 * It has no session floor, unlike `observeLadder`. The floor exists so the app does not suggest a
 * weight on thin evidence; a card that says "from 1 session" is not suggesting anything.
 */
export function summariseByKind(
  rows: MirroredRow[],
  placeId: string,
  kindOf: (exerciseId: string) => string | null,
  kinds: string[],
): { kinds: KindSummary[]; sessions: number } {
  const byKind = new Map<string, Set<number>>(kinds.map((kind) => [kind, new Set<number>()]))
  let sessions = 0

  for (const row of rows) {
    const parsed = schema.safeParse(row.data)
    if (!parsed.success || parsed.data.placeId !== placeId) continue
    let contributed = false

    for (const exercise of parsed.data.exercises ?? []) {
      const kind = exercise.exerciseId == null ? null : kindOf(exercise.exerciseId)
      const bucket = kind == null ? undefined : byKind.get(kind)
      if (bucket == null) continue
      for (const set of exercise.sets ?? []) {
        if (set.weightKg != null && set.weightKg > 0) {
          bucket.add(set.weightKg)
          contributed = true
        }
      }
    }
    if (contributed) sessions += 1
  }

  return {
    kinds: kinds.map((kind) => {
      const weights = [...(byKind.get(kind) ?? [])].sort((a, b) => a - b)
      if (weights.length === 0) {
        return { kind, smallestJumpKg: null, rangeKg: null, seen: false }
      }
      const gramsWeights = weights.map(toGrams)
      const gapsGrams = gramsWeights.slice(1).map((grams, index) => grams - gramsWeights[index]!)
      return {
        kind,
        smallestJumpKg: gapsGrams.length === 0 ? null : toKg(Math.min(...gapsGrams)),
        rangeKg: [weights[0]!, weights[weights.length - 1]!],
        seen: true,
      }
    }),
    sessions,
  }
}


/**
 * Display only, never a chip source. Full racks use the editor's 200 kg preview ceiling.
 * A legacy entry is shown in the account unit (`unit`); a native entry in its OWN unit, whatever
 * the account unit is (D6): "135 lb" is what the rack is, not a conversion of it.
 */
export function describeRack(entry: RackEntry, unit: WeightUnit = 'kg'): { kind: string; detail: string; weights: string } {
  const kind = kindName(entry.kind)
  const base = entry.kind === 'BARBELL' ? 'bar'
    : entry.kind === 'LOADABLE_DUMBBELL' || entry.kind === 'FIXED_DUMBBELL' ? 'handles' : 'base'
  const native = isNative(entry)
  // A legacy figure is kilograms shown in the account unit; a native one is already in its own.
  const show = (value: number): string => (native ? `${value} ${entry.unit}` : formatWeight(value, unit))
  const bare = (value: number): string | number => (native ? value : toDisplay(value, unit))
  const [baseValue, step, min, max] = native
    ? [entry.base, entry.step, entry.min, entry.max]
    : [entry.baseKg, entry.stepKg, entry.minKg, entry.maxKg]
  let inventory: string
  if (entry.mode === 'COUNT') {
    const sizes = new Set(entry.plates.map((plate) => ('size' in plate ? plate.size : plate.sizeKg))).size
    inventory = `${sizes} plate size${sizes === 1 ? '' : 's'}`
  } else if (entry.mode === 'RANGE') {
    inventory = min == null || max == null ? 'Range not set' : `${bare(min)}–${show(max)} range`
  } else {
    inventory = `Full rack · ${step == null ? 'Jump not set' : `${show(step)} jumps`}`
  }
  const { loads, subs } = subsFor(entry, 200)
  const count = subs.length
  const topSub = subs[count - 1]
  const top = topSub == null ? undefined : { kg: kgOfSub(topSub, loads.unit), value: valueOfSub(topSub, loads.unit) }
  return {
    kind,
    detail: `${show(baseValue)} ${base} · ${inventory}`,
    weights: `${count} weight${count === 1 ? '' : 's'}${entry.mode === 'PLENTIFUL' && top ? ` up to ${native ? show(top.value) : formatWeight(top.kg, unit)}` : ''}`,
  }
}
