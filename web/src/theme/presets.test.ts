import { describe, expect, it } from 'vitest'
import { contrastRatio } from '../lib/contrast'
import { deltaE76 } from '../test-utils/deltaE'
import { labelInkFor, PLATE_LABEL_CHALK, PLATE_LABEL_IRON } from './plates'
import { DEFAULT_PRESET_ID, isPresetId, PRESET_IDS, PRESETS } from './presets'
import type { ChromeTokenKey, PresetId } from './types'

const CHROME_KEYS: readonly ChromeTokenKey[] = [
  'ground',
  'surface',
  'raise',
  'line',
  'lineStrong',
  'ink',
  'inkDim',
  'inkMute',
  'warn',
  'accent',
  'accentBg',
  'accentInk',
  'accentText',
  'accentTint',
]

describe('preset completeness', () => {
  it('should_exposeFiveSignalPresets_when_read', () => {
    expect(PRESET_IDS).toHaveLength(5)
    expect([...PRESET_IDS]).toEqual(['night', 'day', 'contrast', 'late', 'okabe'])
  })

  it('should_defaultToNight_when_noPreferenceExists', () => {
    expect(DEFAULT_PRESET_ID).toBe('night')
  })

  it('should_matchTokensJson_when_signalChromeIsRead', () => {
    // Spot-check the design system's own table: Night is the reference, Okabe binds signal to text.
    expect(PRESETS.night.chrome.ground).toBe('#0b0b0c')
    expect(PRESETS.night.chrome.accent).toBe('#ff5b1a')
    expect(PRESETS.day.chrome.accentText).toBe('#ab3307')
    expect(PRESETS.contrast.chrome.lineStrong).toBe('#a3a3a3')
    expect(PRESETS.late.chrome.ink).toBe('#bdb9b1')
    expect(PRESETS.okabe.chrome.accent).toBe(PRESETS.okabe.chrome.ink)
  })

  it('should_bindAccentAndAccentBgToTheSameSignal_when_anyPreset', () => {
    for (const id of PRESET_IDS) {
      expect(PRESETS[id].chrome.accentBg, id).toBe(PRESETS[id].chrome.accent)
    }
  })

  it.each(PRESET_IDS)(
    'should_defineEveryChromeToken_when_preset_%s',
    (id) => {
      // Given a preset / When its chrome is read / Then no key is missing.
      // A partial preset renders a page in two themes at once and must not be shippable.
      const chrome = PRESETS[id].chrome
      for (const key of CHROME_KEYS) {
        expect(chrome[key], `${id}.${key}`).toMatch(/^#[0-9A-Fa-f]{6}$/)
      }
      expect(Object.keys(chrome).sort()).toEqual([...CHROME_KEYS].sort())
    },
  )

  it.each(PRESET_IDS)('should_defineEveryPlateMass_when_preset_%s', (id) => {
    expect(Object.keys(PRESETS[id].plates).sort()).toEqual(
      ['1.25', '10', '15', '2.5', '20', '25', '5'].sort(),
    )
  })

  it.each(PRESET_IDS)('should_carryItsOwnId_when_preset_%s', (id) => {
    // Guards the copy-paste failure: a duplicated entry that still says it is `night`.
    expect(PRESETS[id].id).toBe(id)
  })

  it('should_rejectUnknownValues_when_narrowing', () => {
    expect(isPresetId('night')).toBe(true)
    expect(isPresetId('midnight')).toBe(false)
    // Phase-1 ids are legacy: resolvePresetId maps them, they are no longer presets.
    expect(isPresetId('iron')).toBe(false)
    expect(isPresetId(null)).toBe(false)
    expect(isPresetId(7)).toBe(false)
  })
})

describe('contrast invariants', () => {
  // Floors are the Signal README's, checked in every theme. Day and Okabe fall back to Night for
  // the values tokens.json omits, so the floors bind what actually ships.
  const floor = (id: PresetId, fg: ChromeTokenKey, bgs: readonly ChromeTokenKey[], min: number) => {
    for (const bg of bgs) {
      expect(
        contrastRatio(PRESETS[id].chrome[fg], PRESETS[id].chrome[bg]),
        `${id} ${fg} on ${bg}`,
      ).toBeGreaterThanOrEqual(min)
    }
  }

  it.each(PRESET_IDS)('should_clear7to1_when_ink_%s', (id) => {
    floor(id, 'ink', ['ground', 'surface', 'raise', 'accentTint'], 7)
  })

  it.each(PRESET_IDS)('should_clear45to1_when_inkDim_%s', (id) => {
    floor(id, 'inkDim', ['ground', 'surface', 'raise'], 4.5)
  })

  it.each(PRESET_IDS)('should_clear3to1_when_inkMute_%s', (id) => {
    // inkMute is non-text marks plus text at 24px and above.
    floor(id, 'inkMute', ['ground', 'surface'], 3)
  })

  it.each(PRESET_IDS)('should_clear3to1_when_lineStrong_%s', (id) => {
    floor(id, 'lineStrong', ['ground', 'surface'], 3)
  })

  it.each(PRESET_IDS)('should_clear45to1_when_warn_%s', (id) => {
    floor(id, 'warn', ['ground', 'surface', 'raise'], 4.5)
  })

  it.each(PRESET_IDS)('should_clear45to1_when_accentText_%s', (id) => {
    floor(id, 'accentText', ['ground', 'surface'], 4.5)
  })

  it.each(PRESET_IDS)('should_clear45to1_when_accentInkOnAccentBg_%s', (id) => {
    floor(id, 'accentInk', ['accentBg'], 4.5)
  })

  it.each(PRESET_IDS)('should_beVisibleButQuiet_when_lineOnSurface_%s', (id) => {
    // tokens.json: "visible, never shouting (1.3-2.9:1 on surface)". Contrast is the exception it
    // does not state, so the upper bound is the shared 4:1 ceiling.
    const ratio = contrastRatio(PRESETS[id].chrome.line, PRESETS[id].chrome.surface)
    expect(ratio, `${id} line`).toBeGreaterThanOrEqual(1.25)
    expect(ratio, `${id} line`).toBeLessThanOrEqual(4)
  })

  it.each(PRESET_IDS)('should_stayBelowLineStrong_when_lineIsHairline_%s', (id) => {
    const { line, lineStrong, surface } = PRESETS[id].chrome
    expect(contrastRatio(line, surface), id).toBeLessThan(contrastRatio(lineStrong, surface))
  })

  it.each(PRESET_IDS)('should_beVisible_when_raiseOnSurface_%s', (id) => {
    const { raise, surface } = PRESETS[id].chrome
    expect(contrastRatio(raise, surface), id).toBeGreaterThanOrEqual(1.05)
  })
})

describe('plate invariants', () => {
  it.each(PRESET_IDS)('should_clear45to1_when_plateLabel_%s', (id) => {
    // The mass is set at 13px in the ledger, so plate labels take the small-text floor.
    for (const [mass, fill] of Object.entries(PRESETS[id].plates)) {
      expect(
        contrastRatio(labelInkFor(fill), fill),
        `${id} plate ${mass} (${fill})`,
      ).toBeGreaterThanOrEqual(4.5)
    }
  })

  it('should_pickWhicheverInkReadsBetter_when_resolvingLabel', () => {
    // Given a dark fill and a light fill / When each resolves its label / Then they differ
    expect(labelInkFor('#2A5AA8')).toBe(PLATE_LABEL_CHALK)
    expect(labelInkFor('#F0E442')).toBe(PLATE_LABEL_IRON)
  })

  it.each(PRESET_IDS)('should_notBeConfusableWithAPlate_when_warn_%s', (id) => {
    // Spec §1.2: no plate colour is ever borrowed for a state, and no state colour sits so close
    // to one that a glance confuses them.
    const { warn } = PRESETS[id].chrome
    for (const [mass, fill] of Object.entries(PRESETS[id].plates)) {
      expect(warn.toUpperCase(), `${id} warn equals plate ${mass}`).not.toBe(fill.toUpperCase())
      expect(deltaE76(warn, fill), `${id} warn vs plate ${mass}`).toBeGreaterThanOrEqual(10)
    }
  })

  it('should_remapFourMasses_when_okabe', () => {
    // The colourblind-safe scale differs from standard in exactly the four it needs to.
    const standard = PRESETS.night.plates
    const okabe = PRESETS.okabe.plates
    expect(okabe['25']).toBe('#D55E00')
    expect(okabe['20']).toBe('#0072B2')
    expect(okabe['15']).toBe('#F0E442')
    expect(okabe['10']).toBe('#009E73')
    // …and matches standard everywhere else.
    expect(okabe['5']).toBe(standard['5'])
    expect(okabe['2.5']).toBe(standard['2.5'])
    expect(okabe['1.25']).toBe(standard['1.25'])
  })

  it('should_shareNightsChromeExceptSignal_when_okabe', () => {
    // Okabe is a plate remap, not a new look: Night's chrome, with the signal bound to text so it
    // cannot be mistaken for the orange 25 kg plate.
    const signalKeys: readonly ChromeTokenKey[] = ['accent', 'accentBg', 'accentText', 'accentTint']
    const { okabe, night } = { okabe: PRESETS.okabe.chrome, night: PRESETS.night.chrome }
    for (const key of CHROME_KEYS) {
      if (!signalKeys.includes(key)) expect(okabe[key], key).toBe(night[key])
    }
    expect(okabe.accent).toBe(okabe.ink)
    expect(okabe.accentBg).toBe(okabe.ink)
    expect(okabe.accentText).toBe(okabe.ink)
    expect(okabe.accentTint).toBe('#26272b')
  })
})
