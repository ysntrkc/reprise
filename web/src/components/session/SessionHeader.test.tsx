import { afterEach, beforeEach, describe, expect, it, vi, type Mock } from 'vitest'
import { act, fireEvent, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { db } from '../../db/schema'
import type { DraftUpdate, SessionDraft } from '../../features/session/types'
import SessionHeader from './SessionHeader'

/** The draft the last update `spy` received produces from the page's draft. */
const applied = (spy: Mock) => (spy.mock.calls.at(-1)![0] as DraftUpdate)(draft())

const PLACE_ID = '018f0000-0000-7000-8000-0000000000d1'
const OTHER_PLACE_ID = '018f0000-0000-7000-8000-0000000000d2'

beforeEach(async () => {
  await db.places.clear()
  await db.places.put({
    id: PLACE_ID,
    version: 1,
    updatedAt: '2026-06-01T10:00:00Z',
    deletedAt: null,
    clientUpdatedAt: null,
    data: { name: 'Iron Vault', archived: false },
  })
  await db.places.put({
    id: OTHER_PLACE_ID,
    version: 1,
    updatedAt: '2026-06-01T10:00:00Z',
    deletedAt: null,
    clientUpdatedAt: null,
    data: { name: 'Home', archived: false },
  })
})

const draft = (overrides: Partial<SessionDraft> = {}): SessionDraft => ({
  performedOn: '2026-08-27',
  placeId: PLACE_ID,
  status: 'DRAFT',
  startedAt: null,
  completedAt: null,
  durationSeconds: null,
  perceivedEffort: null,
  note: null,
  routineId: null,
  exercises: [],
  ...overrides,
})

describe('SessionHeader', () => {
  it('should_callOnChangeWithTheNewDate_when_theUserChangesTheDate', () => {
    // given
    const onChange = vi.fn<(update: DraftUpdate) => void>()
    render(<SessionHeader draft={draft()} readOnly={false} onChange={onChange} />)

    // when
    fireEvent.change(screen.getByLabelText('Date'), { target: { value: '2026-09-01' } })

    // then
    expect(applied(onChange)).toEqual({ ...draft(), performedOn: '2026-09-01' })
  })

  it('should_yieldNull_when_theUserClearsThePlaceSelection', async () => {
    // given: the field is a real picker (Task 12), not a raw-id text input — "clearing" it means
    // choosing the empty option, which must resolve to null
    const onChange = vi.fn<(update: DraftUpdate) => void>()
    render(<SessionHeader draft={draft()} readOnly={false} onChange={onChange} />)
    await screen.findByRole('option', { name: 'Iron Vault' })

    // when
    await userEvent.selectOptions(screen.getByLabelText('Place'), 'No place')

    // then: the whole draft, not just the field — this is the only assertion pinning that the
    // Place control leaves every other field alone
    expect(applied(onChange)).toEqual({ ...draft(), placeId: null })
  })

  it('should_emitTheNewPlaceId_when_theUserChoosesADifferentPlace', async () => {
    const onChange = vi.fn<(update: DraftUpdate) => void>()
    render(<SessionHeader draft={draft()} readOnly={false} onChange={onChange} />)
    await screen.findByRole('option', { name: 'Home' })

    // when
    await userEvent.selectOptions(screen.getByLabelText('Place'), OTHER_PLACE_ID)

    // then
    expect(applied(onChange)).toEqual({ ...draft(), placeId: OTHER_PLACE_ID })
  })

  // RULING 3, behaviours 1 and 2: a session logged at a place that has since been archived must
  // still render that place's name, and opening the session must not silently clear the field.
  it('should_resolveTheNameAndKeepItSelected_when_theSessionsPlaceIsArchived', async () => {
    const archivedId = '018f0000-0000-7000-8000-0000000000d3'
    await db.places.put({
      id: archivedId,
      version: 1,
      updatedAt: '2026-06-01T10:00:00Z',
      deletedAt: null,
      clientUpdatedAt: null,
      data: { name: 'Old Gym', archived: true },
    })
    const onChange = vi.fn()

    // when
    render(<SessionHeader draft={draft({ placeId: archivedId })} readOnly={false} onChange={onChange} />)

    // then: the name resolves...
    expect(await screen.findByText('Old Gym (archived)')).toBeInTheDocument()
    // ...the select still holds the archived id as its value...
    expect(screen.getByLabelText('Place')).toHaveValue(archivedId)
    // ...and nothing about rendering it silently told the caller the field had changed
    expect(onChange).not.toHaveBeenCalled()
  })

  describe('workout clock', () => {
    afterEach(() => { vi.useRealTimers() })
    const startedAgo = (seconds: number) => new Date(Date.now() - seconds * 1000).toISOString()

    it('should_showTheElapsedTimeAndKeepTicking_when_aDraftSessionHasStarted', () => {
      // given: a draft session started 42:15 ago
      vi.useFakeTimers({ toFake: ['Date', 'setInterval', 'clearInterval'] })
      render(<SessionHeader draft={draft({ startedAt: startedAgo(42 * 60 + 15) })} readOnly={false} onChange={vi.fn()} />)

      // then
      const clock = screen.getByRole('timer', { name: 'Session time: 42 minutes' })
      expect(clock).toHaveTextContent('42:15')

      // when: five seconds pass
      act(() => { vi.advanceTimersByTime(5000) })

      // then
      expect(clock).toHaveTextContent('42:20')
    })

    it('should_labelTheClockInHoursAndMinutes_when_overAnHour', () => {
      // given / when
      render(<SessionHeader draft={draft({ startedAt: startedAgo(3725) })} readOnly={false} onChange={vi.fn()} />)

      // then
      expect(screen.getByRole('timer', { name: 'Session time: 1 hour 2 minutes' })).toHaveTextContent('1:02:05')
    })

    it.each([
      ['startedAt is null', draft({ startedAt: null })],
      ['the session is completed', draft({ status: 'COMPLETED', startedAt: startedAgo(60), completedAt: new Date().toISOString() })],
    ])('should_hideTheClock_when_%s', (_name, hidden) => {
      // given / when
      render(<SessionHeader draft={hidden} readOnly onChange={vi.fn()} />)

      // then
      expect(screen.queryByRole('timer')).not.toBeInTheDocument()
    })
  })

  it('should_saveTheSessionNote_when_theUserTypesIt', async () => {
    // given
    const onChange = vi.fn<(update: DraftUpdate) => void>()
    render(<SessionHeader draft={draft()} readOnly={false} onChange={onChange} />)

    // when
    await userEvent.type(screen.getByRole('textbox', { name: 'Session note' }), 'Felt strong')

    // then: the whole draft, so nothing else in it changes
    expect(applied(onChange)).toEqual({ ...draft(), note: 'Felt strong' })
  })

  it('should_storeNull_when_theSessionNoteIsCleared', async () => {
    // given
    const onChange = vi.fn<(update: DraftUpdate) => void>()
    render(<SessionHeader draft={draft({ note: 'Felt strong' })} readOnly={false} onChange={onChange} />)
    expect(screen.getByRole('textbox', { name: 'Session note' })).toHaveValue('Felt strong')

    // when
    await userEvent.clear(screen.getByRole('textbox', { name: 'Session note' }))

    // then
    expect(applied(onChange)).toEqual({ ...draft({ note: 'Felt strong' }), note: null })
  })

  it('should_disableBothControls_when_readOnly', () => {
    // given: a completed session, opened read-only
    const readOnlyDraft = draft()

    // when
    render(<SessionHeader draft={readOnlyDraft} readOnly onChange={vi.fn()} />)

    // then
    expect(screen.getByLabelText('Date')).toBeDisabled()
    expect(screen.getByLabelText('Place')).toBeDisabled()
  })
})


it('should_reseedTheNoteBeforeTheNextKeystroke_when_anExternalDraftArrives', async () => {
  // given: a local note was already sent
  const onChange = vi.fn<(update: DraftUpdate) => void>()
  const { rerender } = render(<SessionHeader draft={draft()} readOnly={false} onChange={onChange} />)
  await userEvent.type(screen.getByLabelText('Session note'), 'Local')
  // when: a server copy replaces it while local writes are still pending
  rerender(<SessionHeader draft={draft({ note: 'Server copy' })} readOnly={false} onChange={onChange} />)
  // then
  expect(screen.getByLabelText('Session note')).toHaveValue('Server copy')
  await userEvent.type(screen.getByLabelText('Session note'), '!')
  expect(applied(onChange).note).toBe('Server copy!')
})

it('should_keepNewerTyping_when_theMirrorEchoesEarlierAndLatestNotes', () => {
  // given: two keystrokes precede the first mirror echo
  const onChange = vi.fn<(update: DraftUpdate) => void>()
  const { rerender } = render(<SessionHeader draft={draft()} readOnly={false} onChange={onChange} />)
  fireEvent.change(screen.getByLabelText('Session note'), { target: { value: 'L' } })
  fireEvent.change(screen.getByLabelText('Session note'), { target: { value: 'Lo' } })

  // when / then: each echo preserves the newer local text
  rerender(<SessionHeader draft={draft({ note: 'L' })} readOnly={false} onChange={onChange} />)
  expect(screen.getByLabelText('Session note')).toHaveValue('Lo')
  rerender(<SessionHeader draft={draft({ note: 'Lo' })} readOnly={false} onChange={onChange} />)
  expect(screen.getByLabelText('Session note')).toHaveValue('Lo')
  expect(onChange).toHaveBeenCalledTimes(2)
})
