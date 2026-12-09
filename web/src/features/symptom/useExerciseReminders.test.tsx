import { render, renderHook, screen, waitFor } from '@testing-library/react'
import { beforeEach, describe, expect, it } from 'vitest'
import { db } from '../../db/schema'
import type { SessionExerciseDraft } from '../session/types'
import { formatIsoDay } from '../stats/dates'
import {
  useExerciseReminders,
  type SessionForReminders,
} from './useExerciseReminders'

const SESSION_ID = '018f0000-0000-7000-8000-000000000099'
const EXERCISE_A = '018f0000-0000-7000-8000-000000000001'
const EXERCISE_B = '018f0000-0000-7000-8000-000000000002'
const CARD_A = '018f0000-0000-7000-8000-000000000010'
const CARD_B = '018f0000-0000-7000-8000-000000000020'
const ENTRY_A = '018f0000-0000-7000-8000-000000000100'
const ENTRY_B = '018f0000-0000-7000-8000-000000000200'
const ISSUE_1 = '018f0000-0000-7000-8000-000000000500'

function Probe({ session }: { session: SessionForReminders | null }) {
  const reminders = useExerciseReminders(session)
  const keys = [...reminders.keys()].join(',')
  return <div>
    <output role='status'>{keys}</output>
    <div data-testid='notes'>
      {[...reminders.entries()].map(([id, reminder]) => {
        const title = reminder.issueTitle ?? 'standalone'
        return <span key={id} data-testid={'note-' + id}>{title}</span>
      })}
    </div>
  </div>
}

function exerciseCard(
  id: string,
  exerciseId: string | null,
  overrides: Partial<SessionExerciseDraft> = {},
): SessionExerciseDraft {
  return {
    id,
    exerciseId,
    customName: null,
    orderIndex: 0,
    kind: 'STRENGTH',
    bodyweight: false,
    supersetGroup: null,
    targetSets: 3,
    targetReps: 10,
    targetWeightKg: 60,
    targetDurationSeconds: null,
    targetRestSeconds: 90,
    note: null,
    sets: [],
    ...overrides,
  }
}

async function seedEntry(
  id: string,
  exerciseId: string,
  overrides: {
    occurredOn?: string
    issueId?: string
    relatedSessionId?: string
    deletedAt?: string
  } = {},
): Promise<void> {
  const occurredOn = overrides.occurredOn ?? '2026-09-26'
  const updatedAt = occurredOn + 'T10:00:00Z'
  await db.symptomEntries.put({
    id,
    version: 1,
    updatedAt,
    deletedAt: overrides.deletedAt ?? null,
    clientUpdatedAt: null,
    data: {
      id,
      occurredOn,
      bodyRegion: 'KNEE_LEFT',
      severity: 4,
      description: undefined,
      relatedSessionId: overrides.relatedSessionId,
      relatedExerciseId: exerciseId,
      customExerciseName: undefined,
      issueId: overrides.issueId,
    },
  })
}

async function seedIssue(
  id: string,
  title: string,
  overrides: {
    openedOn?: string
    resolvedOn?: string
    deletedAt?: string
  } = {},
): Promise<void> {
  const openedOn = overrides.openedOn ?? '2026-09-01'
  const updatedAt = openedOn + 'T10:00:00Z'
  await db.symptomIssues.put({
    id,
    version: 1,
    updatedAt,
    deletedAt: overrides.deletedAt ?? null,
    clientUpdatedAt: null,
    data: {
      id,
      title,
      openedOn,
      bodyRegion: undefined,
      resolvedOn: overrides.resolvedOn,
    },
  })
}

beforeEach(async () => {
  await db.open()
  await Promise.all(db.tables.map((table) => table.clear()))
})

describe('useExerciseReminders', () => {
  it('should_updateTheReminder_when_aMirroredEntryIsTombstoned', async () => {
    // Given
    await seedIssue(ISSUE_1, 'Knee recovery')
    await seedEntry(ENTRY_A, EXERCISE_A, { issueId: ISSUE_1 })
    await seedEntry(ENTRY_B, EXERCISE_B)

    const session: SessionForReminders = {
      id: SESSION_ID,
      performedOn: '2026-09-27',
      exercises: [
        exerciseCard(CARD_A, EXERCISE_A),
        exerciseCard(CARD_B, EXERCISE_B),
      ],
    }

    // When
    render(<Probe session={session} />)

    // Then
    await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent(CARD_A))
    expect(screen.getByRole('status')).toHaveTextContent(CARD_B)
    expect(screen.getByTestId('note-' + CARD_A)).toHaveTextContent('Knee recovery')
    expect(screen.getByTestId('note-' + CARD_B)).toHaveTextContent('standalone')

    await db.symptomEntries.update(ENTRY_A, { deletedAt: '2026-09-27T12:00:00Z' })
    await waitFor(() => expect(screen.getByRole('status')).not.toHaveTextContent(CARD_A))
    expect(screen.getByRole('status')).toHaveTextContent(CARD_B)
    expect(screen.queryByTestId('note-' + CARD_A)).toBeNull()
    expect(screen.getByTestId('note-' + CARD_B)).toBeInTheDocument()
  })

  it('should_returnNoReminders_when_sessionIsNull', async () => {
    // Given: a reminder that fires for a real session, so the mirror query is known to have emitted
    await seedEntry(ENTRY_A, EXERCISE_A)
    const session: SessionForReminders = {
      id: SESSION_ID,
      performedOn: '2026-09-27',
      exercises: [exerciseCard(CARD_A, EXERCISE_A)],
    }

    // When
    const { result } = renderHook(() => ({
      live: useExerciseReminders(session),
      none: useExerciseReminders(null),
    }))

    // Then
    await waitFor(() => expect(result.current.live.size).toBe(1))
    await new Promise((resolve) => setTimeout(resolve, 0))
    expect(result.current.none.size).toBe(0)
  })

  it('should_neverFire_when_entryIsRecordedInSameSession', async () => {
    // Given
    await seedEntry(ENTRY_A, EXERCISE_A, { relatedSessionId: SESSION_ID })
    const session: SessionForReminders = {
      id: SESSION_ID,
      performedOn: '2026-09-27',
      exercises: [exerciseCard(CARD_A, EXERCISE_A)],
    }

    // When
    render(<Probe session={session} />)

    // Then
    const status = await screen.findByRole('status')
    await waitFor(() => expect(status).toHaveTextContent(''))
    expect(screen.queryByTestId('note-' + CARD_A)).toBeNull()
  })

  it('should_receiveReminder_when_newCardAddedWithoutDexieChange', async () => {
    // Given
    await seedEntry(ENTRY_A, EXERCISE_A)
    await seedEntry(ENTRY_B, EXERCISE_B)

    const initialSession: SessionForReminders = {
      id: SESSION_ID,
      performedOn: '2026-09-27',
      exercises: [exerciseCard(CARD_A, EXERCISE_A)],
    }
    const sessionWithNewCard: SessionForReminders = {
      id: SESSION_ID,
      performedOn: '2026-09-27',
      exercises: [
        exerciseCard(CARD_A, EXERCISE_A),
        exerciseCard(CARD_B, EXERCISE_B),
      ],
    }

    // When
    const view = render(<Probe session={initialSession} />)

    // Then
    await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent(CARD_A))
    expect(screen.getByRole('status')).not.toHaveTextContent(CARD_B)

    view.rerender(<Probe session={sessionWithNewCard} />)

    expect(screen.getByRole('status')).toHaveTextContent(CARD_A)
    expect(screen.getByRole('status')).toHaveTextContent(CARD_B)
    expect(screen.getByTestId('note-' + CARD_B)).toHaveTextContent('standalone')
  })

  it('should_updateTheReminder_when_anEntryIsModifiedInDexie', async () => {
    // Given
    const otherExercise = '018f0000-0000-7000-8000-000000000999'
    await seedEntry(ENTRY_A, otherExercise)
    const session: SessionForReminders = {
      id: SESSION_ID,
      performedOn: '2026-09-27',
      exercises: [exerciseCard(CARD_A, EXERCISE_A)],
    }

    // When
    render(<Probe session={session} />)

    // Then
    const status = await screen.findByRole('status')
    expect(status).toHaveTextContent('')

    await seedEntry(ENTRY_A, EXERCISE_A)
    await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent(CARD_A))
  })

  it('should_dropReminder_when_mirroredIssueIsTombstonedForOldEntry', async () => {
    // Given
    await seedIssue(ISSUE_1, 'Knee recovery')
    await seedEntry(ENTRY_A, EXERCISE_A, {
      occurredOn: '2026-09-07',
      issueId: ISSUE_1,
    })
    const session: SessionForReminders = {
      id: SESSION_ID,
      performedOn: '2026-09-27',
      exercises: [exerciseCard(CARD_A, EXERCISE_A)],
    }

    // When
    render(<Probe session={session} />)

    // Then
    await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent(CARD_A))
    expect(screen.getByTestId('note-' + CARD_A)).toHaveTextContent('Knee recovery')

    await db.symptomIssues.update(ISSUE_1, { deletedAt: '2026-09-27T12:00:00Z' })
    await waitFor(() => expect(screen.getByRole('status')).not.toHaveTextContent(CARD_A))
  })

  it('should_compareOccurredOnThroughFormatIsoDay_when_verifyingEntryDate', async () => {
    // Given
    await seedEntry(ENTRY_A, EXERCISE_A, { occurredOn: '2026-09-26' })
    const session: SessionForReminders = {
      id: SESSION_ID,
      performedOn: '2026-09-27',
      exercises: [exerciseCard(CARD_A, EXERCISE_A)],
    }

    // When
    const hook = renderHook(() => useExerciseReminders(session))

    // Then
    await waitFor(() => expect(hook.result.current.get(CARD_A)).toBeDefined())
    const reminder = hook.result.current.get(CARD_A)
    expect(reminder).toBeDefined()
    if (reminder != null) {
      expect(formatIsoDay(reminder.entry.occurredOn)).toBe(formatIsoDay('2026-09-26'))
      expect(reminder.daysAgo).toBe(1)
    }
  })
})
