import { existsSync, readFileSync, statSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'

const MAIN = readFileSync(join(import.meta.dirname, '../main.tsx'), 'utf8')
const CSS = readFileSync(join(import.meta.dirname, '../index.css'), 'utf8')
const VITE_CONFIG = readFileSync(join(import.meta.dirname, '../../vite.config.ts'), 'utf8')
const PACKAGE = JSON.parse(
  readFileSync(join(import.meta.dirname, '../../package.json'), 'utf8'),
) as { dependencies?: Record<string, string> }

const SAIRA_FACES = [
  'saira-latin-400-normal.woff2',
  'saira-latin-500-normal.woff2',
  'saira-latin-600-normal.woff2',
  'saira-condensed-latin-600-normal.woff2',
  'saira-condensed-latin-700-normal.woff2',
]

describe('self-hosted type', () => {
  it.each(SAIRA_FACES)('should_hostTheWoff2FaceLocally_when_%s', (filename) => {
    // A CDN link fails with no network and the interface silently falls back to a system stack.
    // Self-hosted woff2 files in src/assets/fonts/ ensure the offline shell bundles them directly.
    const fontPath = join(import.meta.dirname, '../assets/fonts', filename)
    expect(existsSync(fontPath)).toBe(true)
    expect(statSync(fontPath).size).toBeGreaterThan(0)
  })

  it.each([
    { family: 'Saira', weight: 400, file: 'saira-latin-400-normal.woff2' },
    { family: 'Saira', weight: 500, file: 'saira-latin-500-normal.woff2' },
    { family: 'Saira', weight: 600, file: 'saira-latin-600-normal.woff2' },
    { family: 'Saira Condensed', weight: 600, file: 'saira-condensed-latin-600-normal.woff2' },
    { family: 'Saira Condensed', weight: 700, file: 'saira-condensed-latin-700-normal.woff2' },
  ])('should_declareFontFaceWithSwap_when_$family_$weight', ({ family, weight, file }) => {
    const pattern = new RegExp(
      `@font-face\\s*\\{[^}]*font-family:\\s*['"]${family}['"][^}]*font-weight:\\s*${weight}[^}]*font-display:\\s*swap[^}]*url\\([^)]*${file}[^)]*\\)`,
      's',
    )
    expect(CSS).toMatch(pattern)
  })

  it('should_notDependOnFontsourcePackages_when_selfHosting', () => {
    expect(PACKAGE.dependencies?.['@fontsource/barlow']).toBeUndefined()
    expect(PACKAGE.dependencies?.['@fontsource/barlow-condensed']).toBeUndefined()
    expect(MAIN).not.toContain('@fontsource')
  })

  it('should_notLoadFontsFromANetworkOrigin_when_built', () => {
    expect(MAIN).not.toMatch(/fonts\.googleapis\.com|fonts\.gstatic\.com/)
    expect(CSS).not.toMatch(/fonts\.googleapis\.com|fonts\.gstatic\.com/)
  })

  it('should_precacheWoff2_when_theServiceWorkerManifestIsBuilt', () => {
    // vite-plugin-pwa's default globPatterns do NOT include woff2. Without this the fonts are
    // bundled but not precached, and the first offline launch falls back to a system stack — the
    // exact failure self-hosting exists to prevent, arriving one step later.
    expect(VITE_CONFIG).toMatch(/globPatterns\s*:\s*\[[^\]]*woff2/)
  })
})
