import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { applyPreset, LEGACY_PRESET_IDS, readStoredPreset, resolvePresetId, selectPreset, THEME_STORAGE_KEY } from './apply'
import { PRESET_IDS, PRESETS } from './presets'

beforeEach(() => {
  localStorage.clear()
  document.documentElement.removeAttribute('data-theme')
  document.head.querySelector('meta[name="theme-color"]')?.remove()
})

afterEach(() => {
  vi.restoreAllMocks()
})

describe('resolvePresetId', () => {
  it('should_returnThePreset_when_valueIsKnown', () => {
    for (const id of PRESET_IDS) expect(resolvePresetId(id)).toBe(id)
  })

  it('should_mapPhaseOneIdsForward_when_aLegacyValueIsStored', () => {
    // Spec R2: nobody is reset to Night just because the preset names changed.
    for (const [legacy, id] of Object.entries(LEGACY_PRESET_IDS)) {
      expect(resolvePresetId(legacy), legacy).toBe(id)
    }
    expect(LEGACY_PRESET_IDS).toEqual({
      iron: 'night',
      chalk: 'day',
      platform: 'contrast',
      late: 'late',
      okabe: 'okabe',
      nocturne: 'night',
    })
  })

  it('should_notTreatInheritedKeysAsLegacy_when_valueIsAnObjectPrototypeName', () => {
    expect(resolvePresetId('constructor')).toBe('night')
    expect(resolvePresetId('toString')).toBe('night')
  })

  it('should_fallBackToNight_when_nothingIsStored', () => {
    // Given a first run / When resolved / Then the default, not an empty attribute
    expect(resolvePresetId(null)).toBe('night')
  })

  it('should_fallBackToNight_when_valueIsUnknown', () => {
    // A removed preset, a hand-edited value, another application on the same origin. Setting
    // data-theme="midnight" would match no rule and paint a half-themed page.
    expect(resolvePresetId('midnight')).toBe('night')
    expect(resolvePresetId('')).toBe('night')
  })
})

describe('readStoredPreset', () => {
  it('should_readThroughStorage_when_aPresetWasChosen', () => {
    localStorage.setItem(THEME_STORAGE_KEY, 'late')
    expect(readStoredPreset()).toBe('late')
  })

  it('should_returnNight_when_storageThrows', () => {
    vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => {
      throw new DOMException('The operation is insecure.', 'SecurityError')
    })
    expect(readStoredPreset()).toBe('night')
  })
})

describe('applyPreset', () => {
  it('should_setTheAttribute_when_applied', () => {
    applyPreset('day')
    expect(document.documentElement.dataset.theme).toBe('day')
  })

  it('should_createTheThemeColorMeta_when_absent', () => {
    // Given a document with no theme-color tag / When a preset is applied
    applyPreset('contrast')
    // Then the tag exists and carries that preset's ground — a dark app under a light status bar
    // looks broken in a way that is hard to name.
    const meta = document.head.querySelector('meta[name="theme-color"]')
    expect(meta?.getAttribute('content')).toBe(PRESETS.contrast.chrome.ground)
  })

  it('should_updateTheExistingMeta_when_present', () => {
    const meta = document.createElement('meta')
    meta.name = 'theme-color'
    meta.content = '#ffffff'
    document.head.append(meta)

    applyPreset('contrast')

    expect(document.head.querySelectorAll('meta[name="theme-color"]')).toHaveLength(1)
    expect(meta.content).toBe(PRESETS.contrast.chrome.ground)
  })

  it('should_notPersist_when_onlyApplied', () => {
    // applyPreset is the paint; selectPreset is the choice. Keeping them separate is what lets the
    // pre-paint path apply a value it has just read without writing it straight back.
    applyPreset('late')
    expect(localStorage.getItem(THEME_STORAGE_KEY)).toBeNull()
  })
})

describe('selectPreset', () => {
  it('should_applyAndPersist_when_chosen', () => {
    expect(selectPreset('okabe')).toBe(true)
    expect(document.documentElement.dataset.theme).toBe('okabe')
    expect(localStorage.getItem(THEME_STORAGE_KEY)).toBe('okabe')
  })

  it('should_stillApply_when_storageThrowsOnWrite', () => {
    // Given storage that refuses writes / When a preset is chosen
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new DOMException('QuotaExceededError', 'QuotaExceededError')
    })
    // Then the screen changes for this session even though the choice will not survive a reload
    expect(selectPreset('day')).toBe(false)
    expect(document.documentElement.dataset.theme).toBe('day')
  })
})
