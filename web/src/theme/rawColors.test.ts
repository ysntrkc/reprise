import { readdirSync, readFileSync, statSync } from 'node:fs'
import { join, relative } from 'node:path'
import { describe, expect, it } from 'vitest'

/**
 * A source-layer guard for the colour migration to theme tokens. Every screen must speak the nine
 * chrome tokens (`ground`, `surface`, `raise`, `line`, `ink`, `ink-dim`, `ink-mute`, `warn`,
 * `accent`) and never a raw Tailwind palette class or a raw hex literal — those are exactly the
 * classes that stopped inverting when the ground paint went global.
 *
 * Reads files as text with `join(import.meta.dirname, …)`, the same pattern `index.css.test.ts`
 * documents: `new URL(…, import.meta.url)` is rewritten by Vite's static-asset transform into an
 * `http://` URL, which `readFileSync` then rejects.
 */

const SRC_ROOT = join(import.meta.dirname, '..')

/**
 * The token system's own source of truth. `presets.ts` defines the chrome ramp and `plates.ts`
 * defines the (deliberately non-themeable, spec §1.2) plate scale — both are hex by definition,
 * and index.css.test.ts already asserts `index.css` mirrors `presets.ts` exactly. Everywhere else,
 * a colour is a token or it is a defect.
 */
const HEX_ALLOWLIST = new Set(['theme/presets.ts', 'theme/plates.ts'])

const PALETTE_CLASS =
  /\b(?:text|bg|border|ring|from|to|via|divide|outline|decoration|caret|fill|stroke|shadow|placeholder|accent)-(?:gray|slate|zinc|neutral|stone|red|orange|amber|yellow|lime|green|emerald|teal|cyan|sky|blue|indigo|violet|purple|fuchsia|pink|rose|white|black)(?:-[0-9]{2,3})?\b/g

const HEX_LITERAL = /#[0-9A-Fa-f]{3,8}\b/g

const SOURCE_FILE = /\.(?:tsx?|jsx?)$/
const isTestFile = (name: string) => name.includes('.test.') || name.includes('.spec.')

/** Every non-test TypeScript/TSX source file under `src/`, depth-first. */
function collectSourceFiles(dir: string): string[] {
  return readdirSync(dir).flatMap((entry) => {
    const full = join(dir, entry)
    if (statSync(full).isDirectory()) return collectSourceFiles(full)
    if (!SOURCE_FILE.test(entry) || isTestFile(entry)) return []
    return [full]
  })
}

function violationsFor(files: string[], pattern: RegExp): string[] {
  return files.flatMap((file) => {
    const content = readFileSync(file, 'utf8')
    const matches = [...content.matchAll(pattern)].map((match) => match[0])
    return matches.length === 0 ? [] : [`${relative(SRC_ROOT, file)}: ${matches.join(', ')}`]
  })
}

describe('no raw colour outside the token system', () => {
  const files = collectSourceFiles(SRC_ROOT)

  it('should_findAtLeastAFewFiles_when_walkingSrc', () => {
    // Guards the test itself: an empty file list would make every assertion below vacuously pass.
    expect(files.length).toBeGreaterThan(50)
  })

  it('should_carryNoRawTailwindPaletteClass_when_scanningEveryAppFile', () => {
    expect(violationsFor(files, PALETTE_CLASS)).toEqual([])
  })

  it('should_carryNoRawHexLiteral_when_scanningEveryFileOutsideTheTokenSource', () => {
    const scanned = files.filter((file) => !HEX_ALLOWLIST.has(relative(SRC_ROOT, file)))
    expect(violationsFor(scanned, HEX_LITERAL)).toEqual([])
  })
})
