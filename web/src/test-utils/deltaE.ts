import { parseHex, toLinear } from '../lib/contrast'

/*
 * Test-only colour arithmetic. CIE76 ΔE is used for one job the contrast ratio cannot do: two
 * colours of equal luminance can have a 1:1 contrast ratio and still be plainly different hues, so
 * "is this semantic colour confusable with a plate colour?" is a perceptual-distance question, not
 * a contrast one. Only the preset table's tests ask it.
 */

/** D65 white point, the reference for sRGB. */
const WHITE_POINT = { x: 0.95047, y: 1.0, z: 1.08883 } as const

function pivot(t: number): number {
  return t > 216 / 24389 ? Math.cbrt(t) : (841 / 108) * t + 4 / 29
}

function toLab(hex: string): readonly [number, number, number] {
  const [r8, g8, b8] = parseHex(hex)
  const r = toLinear(r8)
  const g = toLinear(g8)
  const b = toLinear(b8)
  const x = (0.4124 * r + 0.3576 * g + 0.1805 * b) / WHITE_POINT.x
  const y = (0.2126 * r + 0.7152 * g + 0.0722 * b) / WHITE_POINT.y
  const z = (0.0193 * r + 0.1192 * g + 0.9505 * b) / WHITE_POINT.z
  const fx = pivot(x)
  const fy = pivot(y)
  const fz = pivot(z)
  return [116 * fy - 16, 500 * (fx - fy), 200 * (fy - fz)]
}

/** CIE76 perceptual distance. Coarser than CIEDE2000, and sufficient for a "not confusable" gate. */
export function deltaE76(a: string, b: string): number {
  const [l1, a1, b1] = toLab(a)
  const [l2, a2, b2] = toLab(b)
  return Math.hypot(l1 - l2, a1 - a2, b1 - b2)
}
