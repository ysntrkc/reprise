import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { describe, expect, it, vi } from 'vitest'
import SessionListActions from './SessionListActions'

describe('SessionListActions', () => {
  it('should_offerUpdateRoutineFirst_when_theCompletedSessionHasARoutine', async () => {
    // Given
    const user = userEvent.setup()
    const onUpdateRoutine = vi.fn()
    render(
      <MemoryRouter>
        <SessionListActions sessionId="session-1" readOnly={true} saving={false} onAdd={vi.fn()} onComplete={vi.fn()}
          onSymptom={vi.fn()} onDeleted={vi.fn()} onSaveAsRoutine={vi.fn()}
          updateRoutineName="Push A" onUpdateRoutine={onUpdateRoutine} />
      </MemoryRouter>,
    )

    // When / Then: the named update comes first, Save as routine second
    const update = screen.getByRole('button', { name: 'Update Push A' })
    expect(update).toHaveClass('min-h-14', 'w-full', 'border', 'border-line-strong', 'font-semibold')
    const buttons = screen.getAllByRole('button')
    expect(buttons[0]).toBe(update)
    expect(buttons[1]).toBe(screen.getByRole('button', { name: 'Save as routine' }))
    await user.click(update)
    expect(onUpdateRoutine).toHaveBeenCalledTimes(1)
  })

  it('should_notOfferUpdateRoutine_when_thereIsNoRoutineOrTheSessionIsADraft', () => {
    // Given: a completed session without a routine, then a draft with one
    const { rerender } = render(
      <MemoryRouter>
        <SessionListActions sessionId="session-1" readOnly={true} saving={false} onAdd={vi.fn()} onComplete={vi.fn()}
          onSymptom={vi.fn()} onDeleted={vi.fn()} onSaveAsRoutine={vi.fn()} />
      </MemoryRouter>,
    )
    expect(screen.queryByRole('button', { name: /^Update / })).not.toBeInTheDocument()

    rerender(
      <MemoryRouter>
        <SessionListActions sessionId="session-1" readOnly={false} saving={false} onAdd={vi.fn()} onComplete={vi.fn()}
          onSymptom={vi.fn()} onDeleted={vi.fn()} updateRoutineName="Push A" onUpdateRoutine={vi.fn()} />
      </MemoryRouter>,
    )
    expect(screen.queryByRole('button', { name: 'Update Push A' })).not.toBeInTheDocument()
  })

  it('should_offerSaveAsRoutine_when_theSessionIsCompleted', async () => {
    // Given
    const user = userEvent.setup()
    const onSaveAsRoutine = vi.fn()

    render(
      <MemoryRouter>
        <SessionListActions
          sessionId="session-1"
          readOnly={true}
          saving={false}
          onAdd={vi.fn()}
          onComplete={vi.fn()}
          onSymptom={vi.fn()}
          onDeleted={vi.fn()}
          onSaveAsRoutine={onSaveAsRoutine}
        />
      </MemoryRouter>,
    )

    // When / Then: "Save as routine" button is offered and rendered first
    const saveButton = screen.getByRole('button', { name: 'Save as routine' })
    expect(saveButton).toBeInTheDocument()
    expect(saveButton).toHaveClass('min-h-14', 'w-full', 'border', 'border-line-strong', 'font-semibold')

    const buttons = screen.getAllByRole('button')
    expect(buttons[0]).toBe(saveButton)

    await user.click(saveButton)
    expect(onSaveAsRoutine).toHaveBeenCalledTimes(1)
  })

  it('should_notOfferSaveAsRoutine_when_theSessionIsADraft', () => {
    // Given
    const onSaveAsRoutine = vi.fn()

    render(
      <MemoryRouter>
        <SessionListActions
          sessionId="session-1"
          readOnly={false}
          saving={false}
          onAdd={vi.fn()}
          onComplete={vi.fn()}
          onSymptom={vi.fn()}
          onDeleted={vi.fn()}
          onSaveAsRoutine={onSaveAsRoutine}
        />
      </MemoryRouter>,
    )

    // Then: "Save as routine" is not offered for draft sessions
    expect(screen.queryByRole('button', { name: 'Save as routine' })).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Complete session' })).toBeInTheDocument()
  })
})
