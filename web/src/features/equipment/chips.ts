import { ladderFor, storableKgIn } from './ladder'
import type { Observed } from './inference'
import { unitOf, type RackEntry } from './model'
import { inSessionDomain, storableKg } from './storable'

/**
 * Same float-kg drift `inference.ts`, `ladder.ts` and `summary.ts` already guard against: float64
 * addition does not land on exact tenths (`0.7 + 0.1` is `0.7999999999999999`). `nextKg` is not
 * display-only here — it is the label of a `<button>` whose tap writes the number straight into
 * `set.weightKg`, so drift here both renders garbage and persists it, feeding the next inference
 * round a poisoned history. This is the fourth such incident on this branch; integer grams throughout.
 */
const toGrams = (kg: number): number => Math.round(kg * 1000)
const toKg = (grams: number): number => grams / 1000

/**
 * Finding 1 (final review round): `ladderFor`'s `ceilingKg` bounds only the unbounded PLENTIFUL
 * mode — COUNT and RANGE are finite by construction and it returns them WHOLE regardless, on
 * purpose (see `ladder.ts` and its regression test: an earlier round bounded `subsetSums` by a
 * ceiling and silently truncated a legitimate COUNT ladder below its true maximum). A realistic
 * commercial-gym barbell in COUNT mode can legitimately enumerate hundreds of rungs up to hundreds
 * of kilos; a fixed-dumbbell RANGE rack can do the same across its own rungs. `ladderFor` keeping
 * the whole truth is correct — the chip row choosing what to show from it is a separate decision,
 * and belongs here, never in `ladderFor`.
 *
 * A row of tappable weights is a shortlist around what the user is doing, not a catalogue of
 * everything the rack could ever produce. So: USED, CURRENT and NEXT chips are never dropped — they
 * are bounded by real history already and are never many — and only REACHABLE chips (real rack
 * capability the user has simply never lifted here, the row's "bonus" state) are trimmed, by
 * distance to the weight the user is actually handling, until the row holds at most this many.
 * Matches `RackEditor.tsx`'s own `PREVIEW_CHIP_LIMIT` for the same reason: past a dozen, a flat row
 * of numbers stops being scannable.
 */
const CHIP_ROW_LIMIT = 12

export type Chip = {
  weightKg: number
  /**
   * `USED` = lifted here. `CURRENT` = in the readout. `NEXT` = the dashed next jump.
   * `REACHABLE` = the rack can load it, but it has never been lifted here.
   */
  state: 'USED' | 'CURRENT' | 'NEXT' | 'REACHABLE'
}

/**
 * The chips screen 06 renders, from three rules applied in this order:
 *
 * 1. A described rack BOUNDS what is offered.
 * 2. History RANKS and labels it: lifted weights are solid, the next jump is dashed, and anything
 *    else the rack can reach but the user has never lifted here is a fourth, distinct state —
 *    `REACHABLE` — so it is never mislabelled as history that does not exist.
 * 3. Nothing bounds what is TYPED — the current value is always present, on the ladder or not.
 *
 * Rules 1 and 3 only look contradictory. The rack constrains the shortcuts, never the input; that
 * is how "never validate against inventory" and the rack editor coexist. See the design spec §6.
 *
 * State precedence, applied in this order: CURRENT beats everything, then USED, then NEXT, then
 * REACHABLE.
 */
export function chipsFor(input: {
  observed: Observed | null
  rack: RackEntry | null
  currentKg: number | null
  excludedToday: number[]
  /** The input and output are rungs. Preserve history at the complete load's precision. */
  hands?: 1 | 2
}): Chip[] {
  const { observed, rack, currentKg, excludedToday, hands = 1 } = input
  if (observed == null) return []

  const nextGrams =
    observed.smallestJumpKg == null
      ? null
      : toGrams(observed.rangeKg[1]) + toGrams(observed.smallestJumpKg)
  const nextKg = nextGrams == null ? null : toKg(nextGrams)

  // Rule 1: the rack bounds the offer. Its ceiling only matters for the unbounded PLENTIFUL mode —
  // COUNT and RANGE are finite by construction and ladderFor returns them whole regardless (see the
  // CHIP_ROW_LIMIT comment above for how the row still stays a shortlist for those two modes). The
  // ceiling is the next jump plus two more steps: a small, explainable window rather than "next
  // plus the whole observed range", which floods the row with chips nobody asked for.
  const ceilingGrams =
    (nextGrams ?? toGrams(observed.rangeKg[1])) + 2 * toGrams(observed.smallestJumpKg ?? 0)
  // Round history-derived chips at the complete load's precision. Described rack chips keep
  // their usual per-rung rounding so the same rack rung shares a hidden key across modes.
  const raw =
    rack == null
      ? [...observed.weights, ...(nextKg == null ? [] : [nextKg])].map((kg) => storableKg(kg * hands) / hands)
      : ladderFor(rack, toKg(ceilingGrams)).map(storableKg)
  // Exclusions are stored at chip precision but the ladder matches them by raw grams, so a
  // quantised chip the user excluded would survive it; drop by the quantised value here.
  const excludedRack = new Set((rack?.exclusions ?? []).map((value) => storableKgIn(value, unitOf(rack!))))
  // A legal rack can reach past numeric(6,2); the ladder keeps those rungs, the offer never does.
  const offered = [...new Set(raw)].filter((kg) => !excludedRack.has(kg) && inSessionDomain(kg * hands))

  const excluded = new Set(excludedToday)
  const used = new Set(observed.weights)

  const chips = offered
    .filter((weightKg) => !excluded.has(weightKg))
    .map(
      (weightKg): Chip => ({
        weightKg,
        state:
          weightKg === currentKg
            ? 'CURRENT'
            : used.has(weightKg)
              ? 'USED'
              : weightKg === nextKg
                ? 'NEXT'
                : 'REACHABLE',
      }),
    )

  // Bound the row (see CHIP_ROW_LIMIT): USED/CURRENT/NEXT are never dropped, REACHABLE-only chips
  // are trimmed to the ones nearest what the user is actually handling.
  const anchorKg = currentKg ?? nextKg ?? observed.rangeKg[1]
  const meaningful = chips.filter((chip) => chip.state !== 'REACHABLE')
  const reachableSlots = Math.max(0, CHIP_ROW_LIMIT - meaningful.length)
  const reachable = chips
    .filter((chip) => chip.state === 'REACHABLE')
    .sort((a, b) => Math.abs(a.weightKg - anchorKg) - Math.abs(b.weightKg - anchorKg))
    .slice(0, reachableSlots)
  const bounded = [...meaningful, ...reachable]

  // Rule 3: a typed weight the ladder does not contain is still the current value.
  const withCurrent =
    currentKg != null && !bounded.some((chip) => chip.weightKg === currentKg)
      ? [...bounded, { weightKg: currentKg, state: 'CURRENT' as const }]
      : bounded

  return [...withCurrent].sort((a, b) => a.weightKg - b.weightKg)
}
