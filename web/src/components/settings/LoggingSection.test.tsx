import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it } from 'vitest'
import { EFFORT_STORAGE_KEY } from '../../theme/preferences'
import { TOUCH_MIN_CLASS } from '../ui/touch'
import LoggingSection from './LoggingSection'

beforeEach(() => localStorage.clear())

describe('LoggingSection', () => {
  it('should_offerTheEffortSwitchOff_when_nothingIsStored', () => {
    // Given nothing stored / When rendered / Then the switch is present and off
    render(<LoggingSection />)
    const control = screen.getByRole('switch', { name: /effort/i })
    expect(control).toBeInTheDocument()
    expect(control).not.toBeChecked()
  })

  it('should_persist_when_switchedOn', async () => {
    // Given the switch off / When it is turned on / Then the choice is written and reflected
    render(<LoggingSection />)
    await userEvent.click(screen.getByRole('switch', { name: /effort/i }))
    expect(localStorage.getItem(EFFORT_STORAGE_KEY)).toBe('true')
    expect(screen.getByRole('switch', { name: /effort/i })).toBeChecked()
  })

  it('should_setTheAcronymsAsAcronyms_when_explainingTheSetting', () => {
    // Spec §5 rule 6. Set lowercase at 13px they read as typos rather than terms.
    // Given / When rendered / Then RIR and RPE appear uppercase
    render(<LoggingSection />)
    expect(screen.getByText(/RIR/)).toBeInTheDocument()
    expect(screen.getByText(/RPE/)).toBeInTheDocument()
  })

  it('should_sayThatExistingValuesStayVisible_when_rendered', () => {
    // The switch governs whether you are ASKED, never whether data is shown. Saying so is what
    // stops it reading as "hide my history". (Renamed from "...when_theSwitchIsOff": the switch is
    // never toggled here, the copy is asserted present regardless of state — the name now says so.)
    // Given / When rendered / Then the copy promises already-recorded values stay on screen
    render(<LoggingSection />)
    expect(screen.getByText(/already recorded/i)).toBeInTheDocument()
  })

  it('should_meetTheTouchFloor_when_rendered', () => {
    // The same regression Task 13 found and repaired on AppearanceSection's rows applies here:
    // the wrapping `<label>`, not just the switch itself, must carry the 44px floor.
    // Given / When rendered
    render(<LoggingSection />)
    // Then the whole row meets the floor in both dimensions
    const control = screen.getByRole('switch', { name: /effort/i })
    expect(control.closest('label')).toHaveClass(...TOUCH_MIN_CLASS.split(/\s+/))
  })

  it('should_renderChecked_when_theStoredPreferenceIsOn', () => {
    // A native checkbox toggles itself on click regardless of whether `checked` is actually bound
    // to state, which masks a missing binding in every other test here. This is the one test that
    // exercises the read path instead of the write path: pre-seed storage, mount cold, and check
    // nothing but the initial render — no click involved.
    // Given a previously-saved "on" preference / When the screen is (re)opened
    localStorage.setItem(EFFORT_STORAGE_KEY, 'true')
    render(<LoggingSection />)
    // Then the switch reflects it on first paint
    expect(screen.getByRole('switch', { name: /effort/i })).toBeChecked()
  })
})

describe('rest sound switch', () => {
  it('should_beOn_when_nothingIsStored', () => {
    // Given nothing stored / When rendered / Then the sound is on by default
    render(<LoggingSection />)
    expect(screen.getByRole('switch', { name: 'Sound at end of rest' })).toBeChecked()
  })

  it('should_persistOffAndOn_when_toggled', async () => {
    // Given / When
    render(<LoggingSection />)
    const control = screen.getByRole('switch', { name: 'Sound at end of rest' })
    await userEvent.click(control)

    // Then the choice is written and reflected, and toggling back restores it
    expect(localStorage.getItem('reprise.rest.sound')).toBe('false')
    expect(control).not.toBeChecked()
    await userEvent.click(control)
    expect(localStorage.getItem('reprise.rest.sound')).toBe('true')
    expect(control).toBeChecked()
  })

  it('should_renderUnchecked_when_theStoredPreferenceIsOff', () => {
    // Given a saved "off" / When mounted cold / Then the first paint shows it, with no click involved
    localStorage.setItem('reprise.rest.sound', 'false')
    render(<LoggingSection />)
    expect(screen.getByRole('switch', { name: 'Sound at end of rest' })).not.toBeChecked()
  })

  it('should_sayWhereTheToneCanPlay_when_rendered', () => {
    // Given / When / Then a locked iPhone cannot play it, and the row must not promise otherwise
    render(<LoggingSection />)
    expect(screen.getByText('A short tone at 0:00. iPhone plays it only while Reprise is open; a locked phone stays silent.')).toBeInTheDocument()
  })

  it('should_meetTheTouchFloor_when_rendered', () => {
    // Given / When / Then the whole row, not only the switch, carries the floor
    render(<LoggingSection />)
    expect(screen.getByRole('switch', { name: 'Sound at end of rest' }).closest('label')).toHaveClass(...TOUCH_MIN_CLASS.split(/\s+/))
  })
})

it('should_offerAllRestDurationsAndPersistOff_when_selectingDefaults', async () => {
  // Given
  render(<LoggingSection />)
  const sets = screen.getByRole('combobox', { name: 'Rest between sets' })
  const exercises = screen.getByRole('combobox', { name: 'Rest between exercises' })
  // When / Then
  expect(sets).toHaveValue('120')
  expect(exercises).toHaveValue('180')
  expect(sets.querySelectorAll('option')).toHaveLength(20)
  expect(Array.from(sets.querySelectorAll('option')).map((option) => option.textContent)).toEqual(['Off', '0:30', '0:45', '1:00', '1:15', '1:30', '1:45', '2:00', '2:15', '2:30', '2:45', '3:00', '3:15', '3:30', '3:45', '4:00', '4:15', '4:30', '4:45', '5:00'])
  expect(sets).toHaveClass(...TOUCH_MIN_CLASS.split(/\s+/))
  await userEvent.selectOptions(sets, 'off')
  await userEvent.selectOptions(exercises, '75')
  expect(sets).toHaveValue('off')
  expect(localStorage.getItem('reprise.rest.betweenSets')).toBe('off')
  expect(localStorage.getItem('reprise.rest.betweenExercises')).toBe('75')
})
