import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { db } from '../../db/schema'
import * as writes from '../../features/session/writes'
import DeleteSessionControl from './DeleteSessionControl'

vi.mock('../../features/session/writes', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../features/session/writes')>()
  return {
    ...actual,
    deleteSession: vi.fn(actual.deleteSession),
  }
})

function renderControl(sessionId: string) {
  return render(
    <MemoryRouter initialEntries={[`/sessions/${sessionId}`]}>
      <Routes>
        <Route path='/sessions/:id' element={<DeleteSessionControl sessionId={sessionId} />} />
        <Route path='/sessions' element={<p>History</p>} />
      </Routes>
    </MemoryRouter>,
  )
}

beforeEach(async () => {
  await db.workoutSessions.clear()
  await db.outbox.clear()
})

describe('DeleteSessionControl', () => {
  it('should_renderDeleteSessionButton_when_initiallyMounted', () => {
    // given / when
    renderControl('session-1')

    // then
    expect(screen.getByRole('button', { name: 'Delete session' })).toBeInTheDocument()
    expect(
      screen.queryByText('Delete this session? Its exercises and sets are deleted too.'),
    ).not.toBeInTheDocument()
  })

  it('should_revealConfirmationPrompt_when_deleteSessionIsClicked', async () => {
    // given
    renderControl('session-1')

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Delete session' }))

    // then
    expect(
      screen.getByText('Delete this session? Its exercises and sets are deleted too.'),
    ).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Confirm delete' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Cancel' })).toBeInTheDocument()
  })

  it('should_hideConfirmationPrompt_when_cancelIsClicked', async () => {
    // given
    renderControl('session-1')
    await userEvent.click(screen.getByRole('button', { name: 'Delete session' }))

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Cancel' }))

    // then
    expect(
      screen.queryByText('Delete this session? Its exercises and sets are deleted too.'),
    ).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Delete session' })).toBeInTheDocument()
  })

  it('should_callDeleteSessionAndNavigate_when_confirmDeleteIsClicked', async () => {
    // given
    const sessionId = '018f0000-0000-7000-8000-000000000001'
    await db.workoutSessions.put({
      id: sessionId,
      version: 1,
      updatedAt: '2026-08-27T09:00:00Z',
      deletedAt: null,
      clientUpdatedAt: null,
      data: {
        id: sessionId,
        version: 1,
        performedOn: '2026-08-27',
        status: 'DRAFT',
        exercises: [],
      },
    })
    renderControl(sessionId)
    await userEvent.click(screen.getByRole('button', { name: 'Delete session' }))

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Confirm delete' }))

    // then
    expect(await screen.findByText('History')).toBeInTheDocument()
    expect(await db.workoutSessions.get(sessionId)).toBeUndefined()
    expect(writes.deleteSession).toHaveBeenCalledWith(db, sessionId, expect.any(String))
  })

  it('should_showInlineErrorAlert_when_deleteSessionFails', async () => {
    // given
    vi.mocked(writes.deleteSession).mockRejectedValueOnce(new Error('Could not delete session'))
    renderControl('session-1')
    await userEvent.click(screen.getByRole('button', { name: 'Delete session' }))

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Confirm delete' }))

    // then
    expect(await screen.findByRole('alert')).toHaveTextContent('Could not delete session')
    expect(screen.queryByText('History')).not.toBeInTheDocument()
    // and the user can try again
    expect(screen.getByRole('button', { name: 'Confirm delete' })).toBeEnabled()
  })
})
