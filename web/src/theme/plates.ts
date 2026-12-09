import { contrastRatio } from '../lib/contrast'
import type { PlateMass, PlateScale } from './types'

/**
 * Competition discs already wear a colour per mass that every lifter reads without being taught,
 * so the interface adopts that mapping verbatim (spec §1.2). These are not themeable: the colour
 * *is* the datum, and a user who recolours them can no longer read their own bar.
 */
export const STANDARD_PLATES: PlateScale = {
  '25': '#C33429',
  '20': '#2A5AA8',
  '15': '#C9A227',
  // Darkened from the design handoff's #3E7C4A, which reached only 4.40:1 with either label ink —
  // it sat in the luminance dead zone where neither chalk nor iron clears the floor. ΔE 0.93.
  '10': '#3D7A49',
  '5': '#F2F0EA',
  '2.5': '#C33429',
  '1.25': '#A9AEB5',
} as const

/**
 * Okabe–Ito. Red/green is precisely the pair deuteranopia collapses, so a fixed standard is a
 * barrier rather than a language for someone who cannot see it. Remapping the whole scale
 * coherently, as a named profile, is the honest fix (spec §1.2).
 */
export const OKABE_PLATES: PlateScale = {
  ...STANDARD_PLATES,
  '25': '#D55E00',
  '20': '#0072B2',
  '15': '#F0E442',
  '10': '#009E73',
} as const

/** Only competition masses have a colour on the plate scale. */
export function isPlateMass(value: string): value is PlateMass {
  return Object.hasOwn(STANDARD_PLATES, value)
}

export const PLATE_LABEL_CHALK = '#F2F0EA'
export const PLATE_LABEL_IRON = '#17181A'

/**
 * The label ink is resolved, not assigned. Picking by hand is how a 4.40:1 pair ships; picking the
 * better of the two candidates makes a badly-chosen label impossible.
 */
export function labelInkFor(fill: string): string {
  return contrastRatio(PLATE_LABEL_CHALK, fill) >= contrastRatio(PLATE_LABEL_IRON, fill)
    ? PLATE_LABEL_CHALK
    : PLATE_LABEL_IRON
}
