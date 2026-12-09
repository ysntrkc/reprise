import { OKABE_PLATES, STANDARD_PLATES } from './plates'
import type { ChromeTokens, Preset, PresetId } from './types'

/**
 * The single source of truth for every colour in the application. `index.css` mirrors these values
 * into CSS custom properties, and `index.css.test.ts` asserts the mirror has not drifted.
 *
 * Values are the Signal design system's (`docs/design-system/tokens.json`). Where that file omits a
 * per-theme value, Night's is used: `signal-ink` is listed for night/contrast/late only (Day takes
 * Night's), and Okabe lists only the signal roles it rebinds. `presets.test.ts` checks the contrast
 * floors in every theme.
 */

const NIGHT_CHROME: ChromeTokens = {
  ground: '#0b0b0c',
  surface: '#151517',
  raise: '#1f2023',
  line: '#2e2f33',
  lineStrong: '#6f7178',
  ink: '#f4f4f1',
  inkDim: '#a5a6aa',
  inkMute: '#7b7c81',
  warn: '#ffcc4d',
  accent: '#ff5b1a',
  accentBg: '#ff5b1a',
  accentInk: '#0b0b0c',
  accentText: '#ff7a45',
  accentTint: '#2b1409',
} as const

export const PRESETS: Readonly<Record<PresetId, Preset>> = {
  night: {
    id: 'night',
    label: 'Night',
    note: 'default',
    chrome: NIGHT_CHROME,
    plates: STANDARD_PLATES,
  },
  day: {
    id: 'day',
    label: 'Day',
    note: 'bright gyms',
    chrome: {
      ground: '#ebeae6',
      surface: '#f7f6f3',
      raise: '#ffffff',
      line: '#d3d1cb',
      lineStrong: '#85837c',
      ink: '#0b0b0c',
      inkDim: '#55565b',
      inkMute: '#808186',
      warn: '#855600',
      accent: '#e8490f',
      accentBg: '#e8490f',
      accentInk: '#0b0b0c',
      accentText: '#ab3307',
      accentTint: '#fbe2d5',
    },
    plates: STANDARD_PLATES,
  },
  contrast: {
    id: 'contrast',
    label: 'Contrast',
    note: 'maximum contrast',
    chrome: {
      ground: '#000000',
      surface: '#0a0a0a',
      raise: '#171717',
      line: '#5a5a5a',
      lineStrong: '#a3a3a3',
      ink: '#ffffff',
      inkDim: '#d9d9d9',
      inkMute: '#adadad',
      warn: '#ffd966',
      accent: '#ff7a33',
      accentBg: '#ff7a33',
      accentInk: '#000000',
      accentText: '#ff8c4d',
      accentTint: '#361502',
    },
    plates: STANDARD_PLATES,
  },
  late: {
    id: 'late',
    label: 'Late',
    note: 'dimmed',
    chrome: {
      ground: '#070708',
      surface: '#0e0f10',
      raise: '#17181b',
      line: '#25262a',
      lineStrong: '#5f6167',
      ink: '#bdb9b1',
      inkDim: '#8a8882',
      inkMute: '#66655f',
      warn: '#bf9a40',
      accent: '#c9561f',
      accentBg: '#c9561f',
      accentInk: '#070708',
      accentText: '#d4703f',
      accentTint: '#1d1008',
    },
    plates: STANDARD_PLATES,
  },
  okabe: {
    id: 'okabe',
    label: 'Okabe',
    note: 'colourblind-safe plates',
    // Night's chrome with the signal bound to text, so it can never be mistaken for the orange
    // 25 kg plate (tokens.json `signal`). The tint is the one value tokens.json gives it.
    chrome: {
      ...NIGHT_CHROME,
      accent: NIGHT_CHROME.ink,
      accentBg: NIGHT_CHROME.ink,
      accentText: NIGHT_CHROME.ink,
      accentTint: '#26272b',
    },
    plates: OKABE_PLATES,
  },
} as const

export const PRESET_IDS: readonly PresetId[] = Object.keys(PRESETS) as PresetId[]

export const DEFAULT_PRESET_ID: PresetId = 'night'

export function isPresetId(value: unknown): value is PresetId {
  return typeof value === 'string' && Object.hasOwn(PRESETS, value)
}
