import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it } from 'vitest'
import { THEME_STORAGE_KEY } from '../../theme/apply'
import { PRESETS, PRESET_IDS } from '../../theme/presets'
import { TOUCH_MIN_CLASS } from '../ui/touch'
import AppearanceSection from './AppearanceSection'

beforeEach(() => {
  localStorage.clear()
  document.documentElement.removeAttribute('data-theme')
})

describe('AppearanceSection', () => {
  it('should_offerEveryPreset_when_rendered', () => {
    // Given / When the section renders
    render(<AppearanceSection />)
    // Then it is a native radio group carrying one radio per preset
    const group = screen.getByRole('radiogroup', { name: /colour profile/i })
    expect(group).toBeInTheDocument()
    for (const id of PRESET_IDS) {
      expect(
        screen.getByRole('radio', { name: new RegExp(PRESETS[id].label, 'i') }),
      ).toBeInTheDocument()
    }
  })

  it('should_markNightAsChosen_when_nothingIsStored', () => {
    // Given nothing stored / When rendered / Then the default preset is the checked radio
    render(<AppearanceSection />)
    expect(screen.getByRole('radio', { name: /Night/i })).toBeChecked()
  })

  it('should_applyAndPersist_when_anotherPresetIsChosen', async () => {
    // Given the default / When Contrast is chosen
    render(<AppearanceSection />)
    await userEvent.click(screen.getByRole('radio', { name: /Contrast/i }))
    // Then the document repaints and the choice survives a reload
    expect(document.documentElement.dataset.theme).toBe('contrast')
    expect(localStorage.getItem(THEME_STORAGE_KEY)).toBe('contrast')
    expect(screen.getByRole('radio', { name: /Contrast/i })).toBeChecked()
  })

  it('should_explainWhatEachPresetIsFor_when_listed', () => {
    // "Okabe" means nothing without its note; the note is what makes the list choosable.
    // Given / When rendered / Then the reason-to-exist phrase sits beside the name
    render(<AppearanceSection />)
    expect(screen.getByText(/colourblind-safe plates/i)).toBeInTheDocument()
    expect(screen.getByText(/maximum contrast/i)).toBeInTheDocument()
  })

  it('should_meetTheTouchFloor_when_rendered', () => {
    // Task 13 found and repaired a regression that put `min-h-touch` on a plain `<div>`, leaving
    // only the radio and its short name clickable. This is the guard that repair shipped without:
    // every row's wrapping `<label>` — the whole clickable strip — must carry the touch floor.
    // Given / When rendered
    render(<AppearanceSection />)
    // Then every preset row meets the 44px floor in both dimensions
    for (const id of PRESET_IDS) {
      const radio = screen.getByRole('radio', { name: new RegExp(PRESETS[id].label, 'i') })
      expect(radio.closest('label')).toHaveClass(...TOUCH_MIN_CLASS.split(/\s+/))
    }
  })

  it('should_paintEachSwatchFromThatPresetsOwnTokens_when_listed', () => {
    // The swatch is painted from the token table via inline styles so it can never disagree with
    // what choosing that preset does. If a swatch stopped reflecting its preset — hardcoded, wired
    // to the wrong id, or moved onto a utility class jsdom cannot resolve — this fails.
    // Given every preset / When its row renders
    const { container } = render(<AppearanceSection />)
    for (const id of PRESET_IDS) {
      const swatch = container.querySelector(`[data-preset-swatch="${id}"]`)
      // Then that preset's swatch wears that preset's own ground and hairline
      expect(swatch).toHaveStyle({ backgroundColor: PRESETS[id].chrome.ground })
      expect(swatch).toHaveStyle({ borderColor: PRESETS[id].chrome.line })
    }
  })
})
