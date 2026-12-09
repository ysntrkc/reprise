import { readLocal, writeLocal } from './storage'
import { DEFAULT_PRESET_ID, isPresetId, PRESETS } from './presets'
import type { PresetId } from './types'

export const THEME_STORAGE_KEY = 'reprise.theme'

/**
 * Phase-1 ids (Iron, Chalk, Platform, Nocturne) still sit in some browsers' storage. They map
 * forward so nobody is reset to the default by a rename (phase-2 spec R2). The pre-paint script in
 * `index.html` repeats this map; `index.css.test.ts` pins the two together.
 */
export const LEGACY_PRESET_IDS: Readonly<Record<string, PresetId>> = {
  iron: 'night',
  chalk: 'day',
  platform: 'contrast',
  late: 'late',
  okabe: 'okabe',
  nocturne: 'night',
}

/**
 * Three states, not two (spec §3.3): a known id (current or legacy), nothing stored, and something stored that is not
 * a known preset. The third is the one that matters — setting `data-theme` to a value no rule
 * matches yields a half-themed page rather than an obvious failure.
 */
export function resolvePresetId(stored: string | null): PresetId {
  if (isPresetId(stored)) return stored
  const legacy = stored !== null && Object.hasOwn(LEGACY_PRESET_IDS, stored) ? LEGACY_PRESET_IDS[stored] : undefined
  return legacy ?? DEFAULT_PRESET_ID
}

export function readStoredPreset(): PresetId {
  return resolvePresetId(readLocal(THEME_STORAGE_KEY))
}

/** The `<meta name="theme-color">` tag, created if the document does not already carry one. */
function themeColorMeta(doc: Document): HTMLMetaElement {
  const existing = doc.head.querySelector<HTMLMetaElement>('meta[name="theme-color"]')
  if (existing !== null) return existing

  const meta = doc.createElement('meta')
  meta.name = 'theme-color'
  doc.head.append(meta)
  return meta
}

/** Paint only. Does not persist, so the pre-paint path can apply what it just read. */
export function applyPreset(id: PresetId, doc: Document = document): void {
  doc.documentElement.dataset.theme = id
  themeColorMeta(doc).content = PRESETS[id].chrome.ground
}

/**
 * Apply and remember. Returns whether the choice was persisted — it still takes effect for this
 * session either way, because a device that cannot store preferences should not be a device that
 * cannot change them.
 */
export function selectPreset(id: PresetId, doc: Document = document): boolean {
  applyPreset(id, doc)
  return writeLocal(THEME_STORAGE_KEY, id)
}
