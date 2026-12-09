import { useRef } from 'react'
import { fireEvent, render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import { useModalDialog } from './useModalDialog'

function Dialog({ onClose, trigger, initialFocus }: {
  onClose: () => void; trigger: HTMLButtonElement; initialFocus?: string
}) {
  const ref = useRef<HTMLDivElement>(null)
  const onKeyDown = useModalDialog(ref, { onClose, returnFocus: { current: trigger }, initialFocus })
  return <div ref={ref} role="dialog" onKeyDown={onKeyDown}>
    <button disabled>Disabled</button>
    <button>First</button>
    <input aria-label="Input" />
    <select aria-label="Select"><option>Option</option></select>
    <textarea aria-label="Notes" />
    <a href="/library">Library</a>
    <div tabIndex={0}>Last</div>
    <div tabIndex={-1}>Not tabbable</div>
  </div>
}

describe('useModalDialog', () => {
  it('should_focusFirstEnabledControl_when_noInitialSelectorIsGiven', () => {
    const trigger = document.createElement('button')
    const { unmount } = render(<Dialog onClose={vi.fn()} trigger={trigger} />)
    expect(screen.getByRole('button', { name: 'First' })).toHaveFocus()
    unmount()
  })
  it('should_lockRestoreFocusAndTrapAllControls_when_opened', () => {
    const trigger = document.createElement('button')
    document.body.append(trigger)
    document.body.style.overflow = 'auto'
    const onClose = vi.fn()
    const { unmount, rerender } = render(<Dialog onClose={onClose} trigger={trigger} initialFocus="textarea" />)
    expect(screen.getByLabelText('Notes')).toHaveFocus()
    expect(document.body.style.overflow).toBe('hidden')
    const first = screen.getByRole('button', { name: 'First' })
    const last = screen.getByText('Last')
    first.focus()
    fireEvent.keyDown(first, { key: 'Tab', shiftKey: true })
    expect(last).toHaveFocus()
    fireEvent.keyDown(last, { key: 'Tab' })
    expect(first).toHaveFocus()
    const latestClose = vi.fn()
    rerender(<Dialog onClose={latestClose} trigger={trigger} initialFocus="textarea" />)
    fireEvent.keyDown(first, { key: 'Escape' })
    expect(latestClose).toHaveBeenCalledOnce()
    expect(onClose).not.toHaveBeenCalled()
    unmount()
    expect(document.body.style.overflow).toBe('auto')
    expect(trigger).toHaveFocus()
    trigger.remove()
    document.body.style.overflow = ''
  })
})
