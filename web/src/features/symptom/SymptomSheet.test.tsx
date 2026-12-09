import 'fake-indexeddb/auto'
import { fireEvent, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { db } from '../../db/schema'
import SymptomSheet from './SymptomSheet'

vi.mock('./writes', () => ({
  saveSymptom: vi.fn().mockResolvedValue('symptom-id'),
  saveSymptomWithNewIssue: vi.fn().mockResolvedValue({
    symptomId: 'symptom-id',
    issueId: 'issue-id',
  }),
}))

const prefill = {
  occurredOn: '2026-09-23',
  relatedSessionId: '018f0000-0000-7000-8000-000000000001',
}

beforeEach(async () => {
  vi.clearAllMocks()
  await db.open()
  await db.symptomIssues.clear()
  await db.workoutSessions.clear()
  await db.exercises.clear()
})

afterEach(() => {
  document.body.style.overflow = ''
})

describe('SymptomSheet', () => {
  it('should_callOnClose_when_escapePressed', async () => {
    // Given
    const user = userEvent.setup()
    const onClose = vi.fn()
    render(<SymptomSheet prefill={prefill} onClose={onClose} />)

    // When
    await user.keyboard('{Escape}')

    // Then
    expect(onClose).toHaveBeenCalledTimes(1)
  })

  it('should_focusCloseButton_when_sheetOpens', () => {
    // Given
    const onClose = vi.fn()

    // When
    render(<SymptomSheet prefill={prefill} onClose={onClose} />)

    // Then
    expect(screen.getByRole('button', { name: 'Close' })).toHaveFocus()
  })

  it('should_wrapFocusToCloseButton_when_tabbingFromSaveButton', async () => {
    // Given
    const user = userEvent.setup()
    render(<SymptomSheet prefill={prefill} onClose={vi.fn()} />)
    const save = screen.getByRole('button', { name: 'Save symptom' })
    save.focus()
    expect(save).toHaveFocus()

    // When
    await user.keyboard('{Tab}')

    // Then
    expect(screen.getByRole('button', { name: 'Close' })).toHaveFocus()
  })

  it('should_wrapFocusToSaveButton_when_shiftTabbingFromCloseButton', async () => {
    // Given
    const user = userEvent.setup()
    render(<SymptomSheet prefill={prefill} onClose={vi.fn()} />)
    const close = screen.getByRole('button', { name: 'Close' })
    close.focus()
    expect(close).toHaveFocus()

    // When
    await user.keyboard('{Shift>}{Tab}{/Shift}')

    // Then
    expect(screen.getByRole('button', { name: 'Save symptom' })).toHaveFocus()
  })

  it('should_restoreFocusToOpener_when_unmounted', () => {
    // Given
    const openerResult = render(<button type='button'>Opener</button>)
    const opener = screen.getByRole('button', { name: 'Opener' })
    opener.focus()
    expect(opener).toHaveFocus()

    // When
    const sheetResult = render(<SymptomSheet prefill={prefill} onClose={vi.fn()} />)
    expect(screen.getByRole('button', { name: 'Close' })).toHaveFocus()
    sheetResult.unmount()

    // Then
    expect(opener).toHaveFocus()
    openerResult.unmount()
  })

  it('should_lockBodyScrollWhileOpenAndRestoreOnUnmount_when_rendered', () => {
    // Given
    document.body.style.overflow = 'scroll'

    // When
    const { unmount } = render(<SymptomSheet prefill={prefill} onClose={vi.fn()} />)

    // Then
    expect(document.body.style.overflow).toBe('hidden')

    // When
    unmount()

    // Then
    expect(document.body.style.overflow).toBe('scroll')
  })

  it('should_closeOnBackdropMouseDown_when_panelMouseDownDoesNotClose', () => {
    // Given
    const onClose = vi.fn()
    render(<SymptomSheet prefill={prefill} onClose={onClose} />)
    const dialog = screen.getByRole('dialog', { name: 'Record symptom' })
    const backdrop = dialog.parentElement!

    // When
    fireEvent.mouseDown(dialog)

    // Then
    expect(onClose).not.toHaveBeenCalled()

    // When
    fireEvent.mouseDown(backdrop)

    // Then
    expect(onClose).toHaveBeenCalledTimes(1)
  })

  it('should_callOnClose_when_closeButtonClicked', async () => {
    // Given
    const user = userEvent.setup()
    const onClose = vi.fn()
    render(<SymptomSheet prefill={prefill} onClose={onClose} />)

    // When
    await user.click(screen.getByRole('button', { name: 'Close' }))

    // Then
    expect(onClose).toHaveBeenCalledTimes(1)
  })

  it('should_callOnClose_when_cancelButtonClickedInForm', async () => {
    // Given
    const user = userEvent.setup()
    const onClose = vi.fn()
    render(<SymptomSheet prefill={prefill} onClose={onClose} />)

    // When
    await user.click(screen.getByRole('button', { name: 'Cancel' }))

    // Then
    expect(onClose).toHaveBeenCalledTimes(1)
  })
})
