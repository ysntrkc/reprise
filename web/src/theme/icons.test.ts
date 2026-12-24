import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'

const PUBLIC_ICONS = join(import.meta.dirname, '../../public/icons')
const LOGOS = join(import.meta.dirname, '../../../docs/design-system/assets/Logos')

describe('the app icons', () => {
  // The three PNGs were a placeholder circle long after the design system had the barbell mark,
  // so the installed PWA and the README showed a different logo from the favicon.
  it.each([
    ['favicon.svg', 'reprise-mark.svg'],
    ['192.png', 'app-icon-192.png'],
    ['512.png', 'app-icon-512.png'],
    ['maskable-512.png', 'app-icon-maskable-512.png'],
  ])('should_matchTheDesignSystemMark_when_%sIsServed', (served, source) => {
    const icon = readFileSync(join(PUBLIC_ICONS, served))
    const mark = readFileSync(join(LOGOS, source))

    expect(icon.equals(mark)).toBe(true)
  })
})
