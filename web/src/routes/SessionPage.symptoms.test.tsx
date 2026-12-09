import 'fake-indexeddb/auto'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { db } from '../db/schema'
import type { SessionDraft } from '../features/session/types'
import { createSession } from '../features/session/writes'
import { readRestTimer, writeRestTimer } from '../features/session/restTimer'
import { formatIsoDay } from '../features/stats/dates'
import SessionPage from './SessionPage'

const CATALOGUE = '018f0000-0000-7000-8000-0000000000c1'
const customName = 'Uncatalogued carry'

const draft: SessionDraft = {
  performedOn: '2026-09-23',
  placeId: null,
  status: 'DRAFT',
  startedAt: null,
  completedAt: null,
  durationSeconds: null,
  perceivedEffort: null,
  note: null,
  routineId: null,
  exercises: [
    {
      id: '018f0000-0000-7000-8000-0000000000e1',
      exerciseId: CATALOGUE,
      customName: null,
      orderIndex: 0,
      kind: 'STRENGTH',
      bodyweight: false,
      supersetGroup: null,
      targetSets: null,
      targetReps: null,
      targetWeightKg: null,
      targetDurationSeconds: null,
      targetRestSeconds: null,
      note: null,
      sets: [],
    },
    {
      id: '018f0000-0000-7000-8000-0000000000e2',
      exerciseId: null,
      customName,
      orderIndex: 1,
      kind: 'STRENGTH',
      bodyweight: false,
      supersetGroup: null,
      targetSets: null,
      targetReps: null,
      targetWeightKg: null,
      targetDurationSeconds: null,
      targetRestSeconds: null,
      note: null,
      sets: [],
    },
  ],
}

async function renderSession(restEndsAt?: number) {
  const id = await createSession(db, draft, '2026-09-23T10:00:00Z')
  if (restEndsAt != null) writeRestTimer(localStorage, { sessionId: id, endsAt: restEndsAt, remainingMs: null, totalMs: 60000 })
  render(
    <MemoryRouter initialEntries={[`/sessions/${id}`]}>
      <Routes><Route path='/sessions/:id' element={<SessionPage />} /></Routes>
    </MemoryRouter>,
  )
  return id
}

beforeEach(async () => {
  await db.open()
  await db.workoutSessions.clear()
  await db.exercises.clear()
  await db.places.clear()
  await db.symptomEntries.clear()
  await db.symptomIssues.clear()
  await db.outbox.clear()
  window.localStorage.clear()
  await db.exercises.put({
    id: CATALOGUE,
    version: 0,
    updatedAt: '2026-09-23T08:00:00Z',
    deletedAt: null,
    clientUpdatedAt: null,
    data: { name: 'Barbell Squat' },
  })
})

describe('session symptom quick-add', () => {
  it('should_prefillSessionAndCatalogueExercise_when_theCardButtonIsPressed', async () => {
    // Given
    const user = userEvent.setup()
    await renderSession()

    // When
    await user.click(await screen.findByRole('button', { name: 'Barbell Squat' }))
    await user.click(await screen.findByRole('button', {
      name: 'Record a symptom for Barbell Squat',
    }))

    // Then
    const sheet = screen.getByRole('dialog', { name: 'Record symptom' })
    expect(within(sheet).getByLabelText('Date')).toHaveValue('2026-09-23')
    expect(within(sheet).getByLabelText('Session')).not.toHaveValue('')
    expect(within(sheet).getByLabelText('Exercise')).toHaveValue(CATALOGUE)
    expect(within(sheet).getByLabelText('Exercise name')).toHaveValue('')
  })

  it('should_prefillTheNameSnapshot_when_theCardHasNoExerciseId', async () => {
    // Given
    const user = userEvent.setup()
    await renderSession()

    // When
    await user.click(await screen.findAllByRole('button', { name: `Next: ${customName}` }).then((buttons) => buttons[0]!))
    await user.click(await screen.findByRole('button', { name: customName }))
    await user.click(await screen.findByRole('button', {
      name: `Record a symptom for ${customName}`,
    }))

    // Then
    const sheet = screen.getByRole('dialog', { name: 'Record symptom' })
    expect(within(sheet).getByLabelText('Exercise')).toHaveValue('')
    expect(within(sheet).getByLabelText('Exercise name')).toHaveValue(customName)
  })

  it('should_keepTheSessionMounted_when_theSheetOpensAndCloses', async () => {
    // Given
    const user = userEvent.setup()
    const targetInstant = Date.now() + 60_000
    const id = await renderSession(targetInstant)
    await user.click(await screen.findByRole('button', { name: '1 of 2' }))
    const sessionHeading = await screen.findByRole('button', {
      name: 'Record symptom for this session',
    })

    // When: opening the sheet and cancelling
    await user.click(sessionHeading)
    const sheet = screen.getByRole('dialog', { name: 'Record symptom' })
    expect(sheet).toBeInTheDocument()
    await user.click(within(sheet).getByRole('button', { name: 'Cancel' }))

    // Then: sheet closes without unmounting the session
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Complete session' })).toBeInTheDocument()

    // When: opening again and saving a symptom
    await user.click(sessionHeading)
    const openedSheet = screen.getByRole('dialog', { name: 'Record symptom' })
    await user.selectOptions(
      within(openedSheet).getByLabelText('Body region'),
      'KNEE_LEFT',
    )
    await user.click(within(openedSheet).getByRole('button', { name: 'Save symptom' }))

    // Then: quick-add must not navigate — the session remains mounted and the rest-timer end
    // instant set before opening is unchanged after saving (R3)
    await vi.waitFor(() => {
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    })
    expect(screen.getByRole('button', { name: 'Complete session' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Skip' })).toBeInTheDocument()
    expect(readRestTimer(window.localStorage)?.endsAt).toBe(targetInstant)
    expect(await db.workoutSessions.get(id)).toBeDefined()
    expect(await db.symptomEntries.count()).toBe(1)
  })

  it('should_renderYesterdayReminderAndIgnoreQuickAdd_when_loggingSession', async () => {
    // Given: an entry from the previous day for Barbell Squat
    const user = userEvent.setup()
    const yesterday = '2026-09-22'
    expect(formatIsoDay(yesterday)).toBe(formatIsoDay('2026-09-22'))
    await db.symptomEntries.put({
      id: '018f0000-0000-7000-8000-000000000001',
      version: 1,
      updatedAt: `${yesterday}T10:00:00Z`,
      deletedAt: null,
      clientUpdatedAt: null,
      data: {
        id: '018f0000-0000-7000-8000-000000000001',
        occurredOn: yesterday,
        bodyRegion: 'KNEE_LEFT',
        severity: 4,
        description: undefined,
        relatedSessionId: undefined,
        relatedExerciseId: CATALOGUE,
        customExerciseName: undefined,
        issueId: undefined,
      },
    })

    await renderSession()

    // Then: Barbell Squat card shows the reminder note, and Uncatalogued carry has no note
    const note = await screen.findByRole('note')
    expect(note).toHaveTextContent('⚠ Left knee · severity 4 · yesterday')
    expect(screen.getAllByRole('note')).toHaveLength(1)

    // When: quick-adding a same-session entry for Barbell Squat
    await user.click(await screen.findByRole('button', { name: 'Barbell Squat' }))
    await user.click(await screen.findByRole('button', {
      name: 'Record a symptom for Barbell Squat',
    }))
    const sheet = screen.getByRole('dialog', { name: 'Record symptom' })
    await user.selectOptions(
      within(sheet).getByLabelText('Body region'),
      'KNEE_LEFT',
    )
    await user.click(within(sheet).getByRole('button', { name: 'Save symptom' }))

    await vi.waitFor(() => {
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    })

    // Then: the same-session entry is in Dexie but does not produce another note
    expect(await db.symptomEntries.count()).toBe(2)
    const notesAfter = screen.getAllByRole('note')
    expect(notesAfter).toHaveLength(1)
    expect(notesAfter[0]).toHaveTextContent('⚠ Left knee · severity 4 · yesterday')
  })
})
