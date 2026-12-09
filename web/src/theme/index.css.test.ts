import { createHash } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'
import { LEGACY_PRESET_IDS } from './apply'
import { PRESET_IDS, PRESETS } from './presets'
import type { ChromeTokenKey } from './types'
import { TOUCH_MIN_CLASS } from '../components/ui/touch'

// Read the token layer as text. Deliberately NOT `new URL('../index.css', import.meta.url)`:
// Vite's static-asset transform rewrites that literal into an `http://` asset URL, which
// `fileURLToPath` then rejects. `import.meta.dirname` sidesteps the transform entirely.
const CSS = readFileSync(join(import.meta.dirname, '../index.css'), 'utf8')

/** `inkDim` in TypeScript is `--reprise-ink-dim` in CSS. */
function cssName(key: ChromeTokenKey): string {
  return `--reprise-${key.replace(/[A-Z]/g, (c) => `-${c.toLowerCase()}`)}`
}

/** The declarations inside one `[data-theme="…"]` block, as a map. */
function blockFor(selector: string): Map<string, string> {
  const index = CSS.indexOf(selector)
  expect(index, `no rule found for ${selector}`).toBeGreaterThanOrEqual(0)
  const open = CSS.indexOf('{', index)
  const close = CSS.indexOf('}', open)
  const body = CSS.slice(open + 1, close)
  const declarations = new Map<string, string>()
  for (const line of body.split(';')) {
    const [name, value] = line.split(':')
    if (name !== undefined && value !== undefined) {
      declarations.set(name.trim(), value.trim())
    }
  }
  return declarations
}

describe('index.css mirrors presets.ts', () => {
  // Two sources of truth is the failure this test exists to prevent: presets.ts is what the
  // contrast suite checks, and index.css is what the browser paints. If they diverge, the audited
  // table is not the one on screen.
  it.each(PRESET_IDS)('should_declareEveryChromeToken_when_preset_%s', (id) => {
    const block = blockFor(`[data-theme='${id}']`)
    for (const [key, value] of Object.entries(PRESETS[id].chrome)) {
      expect(block.get(cssName(key as ChromeTokenKey))?.toUpperCase(), `${id}.${key}`).toBe(
        value.toUpperCase(),
      )
    }
  })

  it('should_bindTheDefaultPresetToBareRoot_when_noAttributeIsSet', () => {
    // A device with no stored preference never gets a `data-theme` attribute, so the default
    // preset must be reachable without one.
    const root = blockFor(':root')
    for (const [key, value] of Object.entries(PRESETS.night.chrome)) {
      expect(root.get(cssName(key as ChromeTokenKey))?.toUpperCase(), key).toBe(value.toUpperCase())
    }
  })
})

describe('tailwind wiring', () => {
  it('should_useThemeInline_when_mappingTokensToUtilities', () => {
    // Without `inline`, Tailwind emits the token's VALUE into :root and the utilities resolve once
    // at the root, so a [data-theme] further down never applies. The switcher then appears to work
    // in the picker and changes nothing on the screens.
    expect(CSS).toMatch(/@theme\s+inline\s*\{/)
  })

  it.each([
    ['--color-ground', '--reprise-ground'],
    ['--color-surface', '--reprise-surface'],
    ['--color-raise', '--reprise-raise'],
    ['--color-line', '--reprise-line'],
    ['--color-line-strong', '--reprise-line-strong'],
    ['--color-ink', '--reprise-ink'],
    ['--color-ink-dim', '--reprise-ink-dim'],
    ['--color-ink-mute', '--reprise-ink-mute'],
    ['--color-warn', '--reprise-warn'],
    ['--color-accent', '--reprise-accent'],
    ['--color-accent-bg', '--reprise-accent-bg'],
    ['--color-accent-ink', '--reprise-accent-ink'],
    ['--color-accent-text', '--reprise-accent-text'],
    ['--color-accent-tint', '--reprise-accent-tint'],
  ])('should_mapAsAVarReference_when_%s', (utility, token) => {
    // The mapping must be `var(--reprise-x)`, not the literal value: the indirection is what makes
    // the utility resolve in the element's own scope.
    const pattern = new RegExp(`${utility}\\s*:\\s*var\\(\\s*${token}\\s*\\)`)
    expect(CSS).toMatch(pattern)
  })

  it('should_declareTheTouchFloor_when_read', () => {
    expect(CSS).toMatch(/--reprise-touch-min\s*:\s*44px/)
    expect(CSS).toMatch(/--spacing-touch\s*:\s*var\(\s*--reprise-touch-min\s*\)/)
  })

  it('should_generateBothTouchFloorUtilities_when_theTokenIsDeclared', () => {
    // The floor is two-dimensional: a 44px-tall, 20px-wide glyph button still misses the target
    // spec §5 rule 1 exists to guarantee. So `TOUCH_MIN_CLASS` must name both axes, and both
    // `min-h-touch` and `min-w-touch` exist only because `--spacing-touch` sits inside the
    // `@theme inline` block — Tailwind v4 derives the whole spacing family (min-w-*, min-h-*, p-*,
    // gap-*, …) from that one namespace entry; declared on bare `:root` it would generate nothing.
    // This suite reads source CSS, not compiled output, so pairing the constant against the token's
    // placement is what pins the real size. (The plain `--spacing-touch` regex above matches either
    // location; `blockFor` here proves it is the utility-generating one.)
    expect(TOUCH_MIN_CLASS.split(/\s+/)).toEqual(
      expect.arrayContaining(['min-h-touch', 'min-w-touch']),
    )
    expect(blockFor('@theme inline').get('--spacing-touch')).toBe('var(--reprise-touch-min)')
  })

  it('should_spendRadiiByRole_when_read', () => {
    // Signal: the scoreboard is square, controls just read as pressable, plates are 3px.
    expect(CSS).toMatch(/--radius-control\s*:\s*2px/)
    expect(CSS).toMatch(/--radius-strip\s*:\s*0(px)?\s*;/)
    expect(CSS).toMatch(/--radius-plate\s*:\s*3px/)
    expect(CSS).toMatch(/--radius-pill\s*:\s*999px/)
  })

  it('should_nameSairaWithARealFallbackStack_when_declaringType', () => {
    expect(CSS).toMatch(
      /--font-sans\s*:\s*'Saira',\s*ui-sans-serif,\s*system-ui,\s*sans-serif/,
    )
    expect(CSS).toMatch(
      /--font-condensed\s*:\s*'Saira Condensed',\s*'Saira',\s*ui-sans-serif,\s*system-ui,\s*sans-serif/,
    )
  })

  it('should_notUseShadows_when_separatingSurfaces', () => {
    // Spec §5 rule 5: separation is a hairline or a value step.
    expect(CSS).not.toMatch(/box-shadow/)
  })
})

describe('device rules actually consume the tokens', () => {
  // The tests above assert tokens are DECLARED and mapped; nothing before this asserted anything
  // CONSUMED them. A mutation deleting the `html`/`body` ground paint and the `:focus-visible`
  // rule left the whole suite green — these three assertions close that.
  it('should_paintTheGroundAndInkOnBody_when_read', () => {
    // Spec §5: every screen is painted from the tokens, not the browser default. Without this
    // rule the tokens exist but nothing on screen ever shows them.
    const bodyBlock = CSS.slice(CSS.indexOf('body {'), CSS.indexOf('body {') + 300)
    expect(bodyBlock).toMatch(/background-color:\s*var\(\s*--reprise-ground\s*\)/)
    expect(bodyBlock).toMatch(/color:\s*var\(\s*--reprise-ink\s*\)/)
  })

  it('should_declareAVisibleFocusRing_when_read', () => {
    // Spec §5 rule 3 — added because there was no focus indicator anywhere before it.
    const index = CSS.indexOf(':focus-visible')
    expect(index, 'no :focus-visible rule found').toBeGreaterThanOrEqual(0)
    const block = CSS.slice(index, CSS.indexOf('}', index))
    expect(block).toMatch(/outline:[^;]*var\(\s*--reprise-accent\s*\)/)
  })

  it('should_respectReducedMotion_when_read', () => {
    // Spec §5 rule 4 — motion only ever answers a user action, never for someone who asked it not
    // to.
    expect(CSS).toMatch(/@media\s*\(\s*prefers-reduced-motion\s*:\s*reduce\s*\)/)
  })
})

const HTML = readFileSync(join(import.meta.dirname, '../../index.html'), 'utf8')
const CADDYFILE = readFileSync(join(import.meta.dirname, '../../Caddyfile'), 'utf8')

/** The text of the one inline script, exactly as the browser reads it. */
function inlineScript(): string {
  const scriptText = /<script(?![^>]*src)[^>]*>([\s\S]*?)<\/script>/i.exec(HTML)?.[1]
  if (scriptText === undefined) throw new Error('no inline script found in index.html')
  return scriptText
}

describe('the pre-paint script', () => {
  it('should_beInlineInTheHead_when_present', () => {
    // main.tsx is a module and therefore deferred, and React renders after first paint: reading
    // the preference there paints Night and then flips, a visible flash on every launch.
    const head = HTML.slice(HTML.indexOf('<head>'), HTML.indexOf('</head>'))
    expect(head).toMatch(/localStorage\.getItem\(\s*'reprise\.theme'\s*\)/)
  })

  it('should_runBeforeTheModuleScript_when_ordered', () => {
    // Both indexes must be real. With the script absent, indexOf returns -1, which is less than
    // any real index — so a bare toBeLessThan passes in exactly the state this test rejects.
    const scriptIndex = HTML.indexOf('reprise.theme')
    const moduleIndex = HTML.indexOf('/src/main.tsx')
    expect(scriptIndex).toBeGreaterThan(-1)
    expect(moduleIndex).toBeGreaterThan(scriptIndex)
  })

  it('should_guardAgainstStorageThatThrows_when_reading', () => {
    const head = HTML.slice(HTML.indexOf('<head>'), HTML.indexOf('</head>'))
    expect(head).toMatch(/try\s*\{/)
    expect(head).toMatch(/catch/)
  })

  it('should_beTheOnlyInlineScriptThePolicyAllows_when_theCaddyfileNamesScriptSources', () => {
    // A policy with a script-src refuses every inline script it does not name, and this one is
    // named by the hash of its text: edit a character of it without updating web/Caddyfile and the
    // app launches unthemed on every device at once. Vite copies the script into the built
    // index.html byte for byte (checked against dist/, 2026-11-11), so the source's hash is the
    // one the browser computes; deploy/smoke.sh repeats the comparison against the served page.
    const hash = createHash('sha256').update(inlineScript()).digest('base64')
    const policies = [...CADDYFILE.matchAll(/^\s*Content-Security-Policy(?:-Report-Only)? "([^"]*)"/gm)]
      .map((match) => match[1] ?? '')
      .filter((policy) => policy.includes('script-src'))
    expect(policies).toHaveLength(1)
    const scriptSrc = policies[0]?.split(';').map((directive) => directive.trim())
      .find((directive) => directive.startsWith('script-src '))
    expect(scriptSrc).toBe(`script-src 'self' 'sha256-${hash}'`)
  })

  it('should_nameTheDirectivesDefaultSrcDoesNotCover_when_thePolicyIsRead', () => {
    // `default-src` is no fallback for base-uri or form-action, so a policy that leaves them out
    // still allows an injected <base> and a form posting to another origin.
    const policy = /Content-Security-Policy(?:-Report-Only)? "([^"]*script-src[^"]*)"/.exec(CADDYFILE)?.[1] ?? ''
    const directives = policy.split(';').map((directive) => directive.trim())
    expect(directives).toEqual(expect.arrayContaining(["base-uri 'self'", "form-action 'self'", "object-src 'none'"]))
  })

  /** An object-literal body in the pre-paint script, as a map. */
  function scriptMap(name: string): Map<string, string> {
    const match = new RegExp(`var ${name} = \\{([^}]*)\\}`).exec(HTML)
    const body = match?.[1]
    if (body === undefined) throw new Error(`no ${name} map found in index.html`)
    const map = new Map<string, string>()
    for (const entry of body.split(',')) {
      const [key, value] = entry.split(':')
      if (key !== undefined && value !== undefined) {
        map.set(key.trim(), value.trim().replace(/['"]/g, ''))
      }
    }
    return map
  }

  it('should_knowEveryPresetsGround_when_paintingTheStatusBar', () => {
    // The script carries its own ground map, a deliberate duplication of presets.ts. Parse the map
    // and compare entry by entry rather than searching the file text: a text search stays green when
    // an entry is deleted or shares another preset's ground, the regression this test catches.
    const map = scriptMap('GROUNDS')
    expect([...map.keys()].sort()).toEqual([...PRESET_IDS].sort())
    for (const id of PRESET_IDS) {
      expect(map.get(id)?.toUpperCase(), `${id} ground`).toBe(
        PRESETS[id].chrome.ground.toUpperCase(),
      )
    }
  })

  it('should_mapLegacyIdsLikeResolvePresetId_when_theScriptReadsStorage', () => {
    // Spec R2: the first paint after the update must already use the mapped theme, so the script
    // repeats the map from apply.ts and this test pins the two together.
    expect(Object.fromEntries(scriptMap('LEGACY'))).toEqual(LEGACY_PRESET_IDS)
  })

  it('should_applyStoredPresetAndMigrateLegacy_when_theScriptRuns', () => {
    // eslint-disable-next-line @typescript-eslint/no-implied-eval
    const execute = new Function('document', 'localStorage', inlineScript()) as (
      doc: Document,
      storage: { getItem: (key: string) => string | null; setItem: () => void; removeItem: () => void; clear: () => void },
    ) => void

    function run(stored: string | null, throws = false) {
      const doc = document.implementation.createHTMLDocument()
      const meta = doc.createElement('meta')
      meta.name = 'theme-color'
      meta.content = '#0b0b0c'
      doc.head.appendChild(meta)

      let storageWritten = false
      const storage = {
        getItem: (key: string) => {
          if (throws) throw new Error('storage disabled')
          return key === 'reprise.theme' ? stored : null
        },
        setItem: () => {
          storageWritten = true
        },
        removeItem: () => {
          storageWritten = true
        },
        clear: () => {
          storageWritten = true
        },
      }

      execute(doc, storage)
      return { doc, meta, wasStorageWritten: () => storageWritten }
    }

    // stored 'chalk' -> data-theme='day' and meta content = Day's ground from PRESETS
    const chalk = run('chalk')
    expect(chalk.doc.documentElement.getAttribute('data-theme')).toBe('day')
    expect(chalk.meta.getAttribute('content')).toBe(PRESETS.day.chrome.ground)
    expect(chalk.wasStorageWritten()).toBe(false)

    // stored 'night' -> 'night'
    const night = run('night')
    expect(night.doc.documentElement.getAttribute('data-theme')).toBe('night')
    expect(night.meta.getAttribute('content')).toBe(PRESETS.night.chrome.ground)
    expect(night.wasStorageWritten()).toBe(false)

    // stored 'constructor' or 'bogus' -> no data-theme set and meta unchanged
    for (const bogus of ['constructor', 'bogus']) {
      const res = run(bogus)
      expect(res.doc.documentElement.hasAttribute('data-theme')).toBe(false)
      expect(res.meta.getAttribute('content')).toBe('#0b0b0c')
      expect(res.wasStorageWritten()).toBe(false)
    }

    // a localStorage whose getItem throws causes no exception
    expect(() => {
      const throwing = run(null, true)
      expect(throwing.doc.documentElement.hasAttribute('data-theme')).toBe(false)
      expect(throwing.meta.getAttribute('content')).toBe('#0b0b0c')
      expect(throwing.wasStorageWritten()).toBe(false)
    }).not.toThrow()
  })

  it('should_shipADefaultThemeColorTag_when_scriptsAreBlocked', () => {
    expect(HTML).toMatch(/<meta\s+name="theme-color"\s+content="#0b0b0c"\s*\/?>/i)
  })
})
