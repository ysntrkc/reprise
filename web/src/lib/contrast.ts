/**
 * Colour arithmetic for the token system. Pure functions over hex strings: this module knows
 * nothing about presets, so the table it validates cannot influence the validator.
 *
 * WCAG relative luminance and contrast ratio are used to hold the ink ramp to its floors
 * (spec §2.1).
 */

const HEX_PATTERN = /^#?([0-9a-f]{6})$/i

/** Channels 0–255. Throws rather than returning NaN, so a typo in the table fails at test time. */
export function parseHex(hex: string): readonly [number, number, number] {
  const match = HEX_PATTERN.exec(hex.trim())
  if (match === null) {
    throw new Error(`Expected a six-digit hex colour, received: ${hex}`)
  }
  const value = Number.parseInt(match[1]!, 16)
  return [(value >> 16) & 0xff, (value >> 8) & 0xff, value & 0xff]
}

/** sRGB companding, per WCAG 2.1. */
export function toLinear(channel: number): number {
  const c = channel / 255
  return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4
}

export function relativeLuminance(hex: string): number {
  const [r, g, b] = parseHex(hex)
  return 0.2126 * toLinear(r) + 0.7152 * toLinear(g) + 0.0722 * toLinear(b)
}

export function contrastRatio(a: string, b: string): number {
  const la = relativeLuminance(a)
  const lb = relativeLuminance(b)
  return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05)
}
