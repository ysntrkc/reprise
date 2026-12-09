import { act, renderHook } from '@testing-library/react'
import { beforeEach, describe, expect, it } from 'vitest'
import { THEME_STORAGE_KEY } from './apply'
import { EFFORT_STORAGE_KEY } from './preferences'
import { useEffortPreference, useThemePreference } from './useThemePreference'

beforeEach(() => {
  localStorage.clear()
  document.documentElement.removeAttribute('data-theme')
})

describe('useThemePreference', () => {
  it('should_reportNight_when_nothingIsStored', () => {
    const { result } = renderHook(() => useThemePreference())
    expect(result.current.presetId).toBe('night')
  })

  it('should_reportTheStoredPreset_when_oneWasChosenEarlier', () => {
    localStorage.setItem(THEME_STORAGE_KEY, 'contrast')
    const { result } = renderHook(() => useThemePreference())
    expect(result.current.presetId).toBe('contrast')
  })

  it('should_reportTheMappedPreset_when_aPhaseOneIdIsStored', () => {
    localStorage.setItem(THEME_STORAGE_KEY, 'chalk')
    const { result } = renderHook(() => useThemePreference())
    expect(result.current.presetId).toBe('day')
  })

  it('should_applyPersistAndReRender_when_chosen', () => {
    // Given the default / When another preset is chosen
    const { result } = renderHook(() => useThemePreference())
    act(() => result.current.choose('day'))
    // Then all three happen: the screen changes, the choice is kept, the hook reports it
    expect(document.documentElement.dataset.theme).toBe('day')
    expect(localStorage.getItem(THEME_STORAGE_KEY)).toBe('day')
    expect(result.current.presetId).toBe('day')
  })
})

describe('useEffortPreference', () => {
  it('should_beOff_when_nothingIsStored', () => {
    const { result } = renderHook(() => useEffortPreference())
    expect(result.current.enabled).toBe(false)
  })

  it('should_persistAndReRender_when_toggled', () => {
    const { result } = renderHook(() => useEffortPreference())
    act(() => result.current.setEnabled(true))
    expect(localStorage.getItem(EFFORT_STORAGE_KEY)).toBe('true')
    expect(result.current.enabled).toBe(true)
  })
})
