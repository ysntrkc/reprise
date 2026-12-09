import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  clearAccountPreferences, readRestDefaults, readRestSound, setRestDefault, writeRestSound,
  EFFORT_STORAGE_KEY, readEffortEnabled, setEffortEnabled,
} from './preferences'

beforeEach(() => localStorage.clear())
afterEach(() => vi.restoreAllMocks())

describe('readEffortEnabled', () => {
  it('should_beOff_when_nothingIsStored', () => {
    // Off by default: on the screen that exists to show one thing, RIR/RPE is a column of
    // permanently empty boxes for someone who has never used it.
    expect(readEffortEnabled()).toBe(false)
  })

  it('should_beOn_when_enabledWasStored', () => {
    localStorage.setItem(EFFORT_STORAGE_KEY, 'true')
    expect(readEffortEnabled()).toBe(true)
  })

  it('should_beOff_when_storedValueIsAnythingElse', () => {
    // Only the exact string 'true' enables it; a hand-edited or stale value falls to the default
    // rather than to a truthy-string surprise.
    localStorage.setItem(EFFORT_STORAGE_KEY, 'yes')
    expect(readEffortEnabled()).toBe(false)
    localStorage.setItem(EFFORT_STORAGE_KEY, 'false')
    expect(readEffortEnabled()).toBe(false)
  })

  it('should_beOff_when_storageThrows', () => {
    vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => {
      throw new DOMException('The operation is insecure.', 'SecurityError')
    })
    expect(readEffortEnabled()).toBe(false)
  })
})

describe('setEffortEnabled', () => {
  it('should_persistBothStates_when_toggled', () => {
    expect(setEffortEnabled(true)).toBe(true)
    expect(readEffortEnabled()).toBe(true)
    expect(setEffortEnabled(false)).toBe(true)
    expect(readEffortEnabled()).toBe(false)
  })

  it('should_reportFailure_when_storageThrows', () => {
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new DOMException('QuotaExceededError', 'QuotaExceededError')
    })
    expect(setEffortEnabled(true)).toBe(false)
  })
})

describe('rest defaults', () => {
  it('should_defaultToTwoAndThreeMinutes_when_absentOrInvalid', () => {
    // Given / When / Then
    expect(readRestDefaults()).toEqual({ betweenSets: 120, betweenExercises: 180 })
    localStorage.setItem('reprise.rest.betweenSets', '31')
    expect(readRestDefaults().betweenSets).toBe(120)
  })
  it('should_persistOffAndDurations_when_selected', () => {
    // Given / When / Then
    expect(setRestDefault('betweenSets', null)).toBe(true)
    expect(setRestDefault('betweenExercises', 75)).toBe(true)
    expect(readRestDefaults()).toEqual({ betweenSets: null, betweenExercises: 75 })
  })
})

describe('rest sound', () => {
  it('should_beOn_when_nothingIsStored', () => {
    // Given / When / Then
    expect(readRestSound()).toBe(true)
  })

  it('should_persistBothStates_when_toggled', () => {
    // Given / When / Then
    expect(writeRestSound(false)).toBe(true)
    expect(readRestSound()).toBe(false)
    expect(localStorage.getItem('reprise.rest.sound')).toBe('false')
    expect(writeRestSound(true)).toBe(true)
    expect(readRestSound()).toBe(true)
  })

  it('should_beOn_when_storageThrows', () => {
    // Given blocked site data / When / Then the default holds rather than a blank screen
    vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => { throw new DOMException('insecure', 'SecurityError') })
    expect(readRestSound()).toBe(true)
  })

  it('should_beForgotten_when_accountPreferencesAreCleared', () => {
    // Given the switch turned off by the previous account
    writeRestSound(false)

    // When the device signs out
    clearAccountPreferences()

    // Then the next account starts from the default
    expect(localStorage.getItem('reprise.rest.sound')).toBeNull()
    expect(readRestSound()).toBe(true)
  })
})
