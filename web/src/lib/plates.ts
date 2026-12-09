import type { Plate } from '../features/equipment/model'

/** The bar most gyms have, and the two lighter ones people actually use. */
export const DEFAULT_BAR_KG = 20
export const BAR_OPTIONS = [20, 15, 10]
export const DEFAULT_PLATES = [25, 20, 15, 10, 5, 2.5, 1.25]
/** The same for a pound rack that described no plates: pounds, never converted from the kg set. */
export const BAR_OPTIONS_LB = [45, 35, 15]
export const DEFAULT_PLATES_LB = [45, 35, 25, 10, 5, 2.5, 1.25]

export type PlateResult = {
  /** Heaviest first, repeated as needed. One side only — the other is the same. */
  perSide: number[]
  /**
   * `target − achieved`. Positive when the available plates cannot reach the target — either
   * because none is light enough or because the rack's counts ran out — negative when the bar
   * alone already exceeds it. Never rounded away: a calculator that silently answers 60 for a
   * target of 61 has the user load something other than what the screen says.
   */
  remainderKg: number
}

/**
 * Work in grams internally. 2.5 and 1.25 kg plates are exactly where binary floating point starts
 * leaving 1.2499999999999998 kg of "remainder" on a load that came out even.
 */
const toGrams = (kg: number): number => Math.round(kg * 1000)

/**
 * Treats every size as available in effectively unlimited quantity — the "Plentiful" rack mode,
 * and the behaviour every caller had before counts existed.
 */
export function unlimited(sizes: number[]): Plate[] {
  return sizes.map((sizeKg) => ({ sizeKg, count: Infinity }))
}

/** One storableKg rounding moves the total by at most 5 g, so at most 2.5 g a side; 3 g covers it. */
const ROUNDING_SLACK_GRAMS = 3

const gcd = (a: number, b: number): number => (b === 0 ? a : gcd(b, a % b))

/**
 * The plates (heaviest first) whose per-side total is the greatest reachable one not above `capGrams`.
 * A greedy pass strands load when counts are limited (15x1 + 10x2 cannot make 20 greedily), so
 * this is a bounded subset-sum, layered from the lightest size up, and the plates are then picked
 * heaviest-first wherever the lighter ones can finish the job — which is exactly what greedy
 * returned whenever greedy was right.
 * Cost is O(sizes x cap x max count per size) with cap in common-divisor units; a count is bounded
 * by cap/size, so an "unlimited" rack never iterates its huge nominal count.
 */
function bestPerSide(capGrams: number, available: Plate[]): number[] {
  const usable = available.filter((p) => toGrams(p.sizeKg) > 0 && p.count > 0)
  // Search in units of the sizes' common divisor (1250 g for a standard kg set), not single grams.
  const unit = usable.reduce((g, p) => gcd(g, toGrams(p.sizeKg)), 0) || 1
  const target = Math.floor(capGrams / unit)
  // A count above target/size can never be used; bounding it here also keeps an "unlimited" count
  // (Infinity) out of the Uint32 distance array, where count + 1 would not fit.
  const plates = usable
    .map((p) => ({ sizeKg: p.sizeKg, grams: toGrams(p.sizeKg) / unit }))
    .map((p, i) => ({ ...p, count: Math.min(usable[i]!.count, Math.floor(target / p.grams)) }))
    .sort((a, b) => a.grams - b.grams)
  // No load above the inventory's own total exists, so a far-away target costs no more than that.
  const cap = Math.min(target, plates.reduce((sum, p) => sum + p.count * p.grams, 0))
  // `steps[j]` pairs a plate with the sums reachable by the plates lighter than it.
  let prev = new Uint8Array(cap + 1)
  prev[0] = 1
  // Distance, in plates of the current size, back to the nearest reachable sum: one pass per size
  // instead of trying every count at every sum. A sum is reachable when that distance is <= count.
  const away = new Uint32Array(cap + 1)
  const steps = plates.map((plate) => {
    const before = prev
    const layer = new Uint8Array(cap + 1)
    for (let s = 0; s <= cap; s++) {
      away[s] = before[s] ? 0 : s >= plate.grams && away[s - plate.grams]! < plate.count ? away[s - plate.grams]! + 1 : plate.count + 1
      layer[s] = away[s]! <= plate.count ? 1 : 0
    }
    prev = layer
    return { plate, before }
  })
  let left = cap
  while (!prev[left]) left -= 1
  const perSide: number[] = []
  for (const { plate, before } of steps.reverse()) {
    let n = Math.min(plate.count, Math.floor(left / plate.grams))
    while (!before[left - n * plate.grams]) n -= 1
    for (let i = 0; i < n; i++) perSide.push(plate.sizeKg)
    left -= n * plate.grams
  }
  return perSide
}

export function platesPerSide(
  targetKg: number,
  barKg: number,
  available: Plate[],
): PlateResult {
  const loadGrams = toGrams(targetKg) - toGrams(barKg)
  if (loadGrams <= 0) {
    return { perSide: [], remainderKg: loadGrams / 1000 }
  }

  // Odd gram counts cannot be split evenly across two sides; the leftover falls into the remainder
  // naturally because the remainder is now "target minus what is physically on the bar".
  const perSideGrams = Math.floor(loadGrams / 2)
  const perSide = bestPerSide(perSideGrams + ROUNDING_SLACK_GRAMS, available)

  const perSideTotalGrams = perSide.reduce((sum, plate) => sum + toGrams(plate), 0)
  const achievedGrams = toGrams(barKg) + 2 * perSideTotalGrams
  // A load within one rounding of the plate set is that set's storable rendering, not a shortfall.
  const gapGrams = toGrams(targetKg) - achievedGrams
  return { perSide, remainderKg: Math.abs(gapGrams) <= 2 * ROUNDING_SLACK_GRAMS - 1 ? 0 : gapGrams / 1000 }
}
