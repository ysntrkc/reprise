import { renderHook, waitFor } from '@testing-library/react'
import { beforeEach, describe, expect, it } from 'vitest'
import type { components } from '../../api/types'
import { db } from '../../db/schema'
import {
  toSymptomEntryRow,
  toSymptomIssueRow,
  useBrokenLinks,
  useSymptomEntries,
  useSymptomIssues,
  useWaitingSymptomIds,
} from './queries'

type SymptomEntryPayload = components['schemas']['SymptomEntryPayload']
type SymptomIssuePayload = components['schemas']['SymptomIssuePayload']

const NOW = '2026-09-23T10:00:00Z'

beforeEach(async () => {
  await db.open()
  await Promise.all(db.tables.map((table) => table.clear()))
})

async function seedEntry(id: string, issueId?: string): Promise<void> {
  const data = {
    id,
    occurredOn: '2026-09-23',
    bodyRegion: 'KNEE_LEFT',
    severity: 0,
    issueId,
    relatedSessionId: 'missing-session',
  } satisfies SymptomEntryPayload
  await db.symptomEntries.put({
    id,
    version: 1,
    updatedAt: NOW,
    deletedAt: null,
    clientUpdatedAt: null,
    data,
  })
}

describe('symptom queries', () => {
  it('should_filterEntriesAndSortNewestFirst_when_regionAndIssueAreSelected', async () => {
    // Given
    await seedEntry('older', 'issue-1')
    const olderData = {
      occurredOn: '2026-09-20',
      bodyRegion: 'KNEE_LEFT',
      severity: 2,
      issueId: 'issue-1',
    } satisfies SymptomEntryPayload
    await db.symptomEntries.update('older', {
      data: olderData,
    })
    await seedEntry('newer', 'issue-1')
    await seedEntry('other', 'issue-2')

    // When
    const hook = renderHook(() =>
      useSymptomEntries({ region: 'KNEE_LEFT', issueId: 'issue-1' }))

    // Then
    await waitFor(() => {
      const ids = hook.result.current?.map((row) => row.id)
      expect(ids).toEqual(['newer', 'older'])
    })
  })

  it('should_filterEntriesByRegion_when_regionFilterIsProvided', async () => {
    // Given
    await seedEntry('knee-entry')
    const headData = {
      id: 'head-entry',
      occurredOn: '2026-09-23',
      bodyRegion: 'HEAD',
      severity: 0,
    } satisfies SymptomEntryPayload
    await db.symptomEntries.put({
      id: 'head-entry',
      version: 1,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: null,
      data: headData,
    })

    // When
    const hook = renderHook(() => useSymptomEntries({ region: 'KNEE_LEFT' }))

    // Then
    await waitFor(() => {
      const ids = hook.result.current?.map((row) => row.id)
      expect(ids).toEqual(['knee-entry'])
    })
  })

  it('should_listOpenIssuesBeforeResolvedIssues_when_read', async () => {
    // Given
    const fixtures = [
      { id: 'open', resolvedOn: undefined },
      { id: 'closed', resolvedOn: '2026-09-22' },
    ]
    for (const fixture of fixtures) {
      const data = {
        title: fixture.id,
        openedOn: '2026-09-20',
        resolvedOn: fixture.resolvedOn,
      } satisfies SymptomIssuePayload
      await db.symptomIssues.put({
        id: fixture.id,
        version: 1,
        updatedAt: NOW,
        deletedAt: null,
        clientUpdatedAt: null,
        data,
      })
    }

    // When
    const hook = renderHook(() => useSymptomIssues())

    // Then
    await waitFor(() => {
      const ids = hook.result.current?.map((row) => row.id)
      expect(ids).toEqual(['open', 'closed'])
    })
  })

  it('should_nameMissingAndRefusedParents_when_anEntryIsWaiting', async () => {
    // Given
    await seedEntry('e1', 'issue-1')
    await db.outbox.put({
      entityType: 'SYMPTOM_ENTRY',
      entityId: 'e1',
      operation: 'UPSERT',
      baseVersion: 1,
      clientUpdatedAt: NOW,
      queuedAt: NOW,
      waitingOn: 'UNRESOLVED_REFERENCE',
      waitingSince: NOW,
    })
    const issueData = {
      title: 'Left knee',
      openedOn: '2026-09-20',
    } satisfies SymptomIssuePayload
    await db.symptomIssues.put({
      id: 'issue-1',
      version: 1,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: null,
      data: issueData,
    })
    await db.deadLetters.add({
      entityType: 'SYMPTOM_ISSUE',
      entityId: 'issue-1',
      reason: 'MALFORMED',
      detail: 'Refused',
      raisedAt: NOW,
    })

    // When
    const hook = renderHook(() => ({
      waiting: useWaitingSymptomIds(),
      broken: useBrokenLinks('e1'),
    }))

    // Then
    await waitFor(() => expect(hook.result.current.waiting.has('e1')).toBe(true))
    await waitFor(() => expect(hook.result.current.broken).toEqual({
      status: 'broken',
      links: ['session', 'issue'],
    }))
  })

  it('should_returnOnlyWaitingEntryIds_when_outboxContainsNonWaitingAndIssueRows', async () => {
    // Given
    await db.outbox.put({
      entityType: 'SYMPTOM_ENTRY',
      entityId: 'entry-waiting',
      operation: 'UPSERT',
      baseVersion: 1,
      clientUpdatedAt: NOW,
      queuedAt: NOW,
      waitingOn: 'UNRESOLVED_REFERENCE',
      waitingSince: NOW,
    })
    await db.outbox.put({
      entityType: 'SYMPTOM_ENTRY',
      entityId: 'entry-ready',
      operation: 'UPSERT',
      baseVersion: 1,
      clientUpdatedAt: NOW,
      queuedAt: NOW,
    })
    await db.outbox.put({
      entityType: 'SYMPTOM_ISSUE',
      entityId: 'issue-waiting',
      operation: 'UPSERT',
      baseVersion: 1,
      clientUpdatedAt: NOW,
      queuedAt: NOW,
      waitingOn: 'UNRESOLVED_REFERENCE',
      waitingSince: NOW,
    })

    // When
    const hook = renderHook(() => useWaitingSymptomIds())

    // Then
    await waitFor(() => {
      expect(hook.result.current).toEqual(new Set(['entry-waiting']))
    })
  })

  it('should_sayNotAcceptedYet_when_aWaitingEntryHasNoIdentifiableBrokenLink', async () => {
    // Given: all referenced rows are present and have no conflict or dead letter.
    await seedEntry('e1')
    const sessionData = {}
    await db.workoutSessions.put({
      id: 'missing-session',
      version: 1,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: null,
      data: sessionData,
    })
    await db.outbox.put({
      entityType: 'SYMPTOM_ENTRY',
      entityId: 'e1',
      operation: 'UPSERT',
      baseVersion: 1,
      clientUpdatedAt: NOW,
      queuedAt: NOW,
      waitingOn: 'UNRESOLVED_REFERENCE',
      waitingSince: NOW,
    })

    // When
    const hook = renderHook(() => useBrokenLinks('e1'))

    // Then
    await waitFor(() => expect(hook.result.current).toEqual({
      status: 'not-accepted-yet',
      links: [],
    }))
  })

  it('should_returnOkStatus_when_entryIsNotWaitingInTheOutbox', async () => {
    // Given
    await seedEntry('e1')

    // When
    const hook = renderHook(() => useBrokenLinks('e1'))

    // Then
    await waitFor(() => expect(hook.result.current).toEqual({
      status: 'ok',
      links: [],
    }))
  })

  it('should_returnOkStatus_when_symptomEntryDoesNotExist', async () => {
    // Given
    const missingId = '0199a1b2-c3d4-7000-8000-000000000099'

    // When
    const hook = renderHook(() => useBrokenLinks(missingId))

    // Then
    await waitFor(() => expect(hook.result.current).toEqual({
      status: 'ok',
      links: [],
    }))
  })

  it('should_nameBrokenExerciseLink_when_relatedExerciseIsMissing', async () => {
    // Given
    const missingExerciseId = '0199a1b2-c3d4-7000-8000-000000000044'
    const data = {
      id: 'e2',
      occurredOn: '2026-09-23',
      bodyRegion: 'KNEE_LEFT',
      severity: 1,
      relatedExerciseId: missingExerciseId,
    } satisfies SymptomEntryPayload
    await db.symptomEntries.put({
      id: 'e2',
      version: 1,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: null,
      data,
    })
    await db.outbox.put({
      entityType: 'SYMPTOM_ENTRY',
      entityId: 'e2',
      operation: 'UPSERT',
      baseVersion: 1,
      clientUpdatedAt: NOW,
      queuedAt: NOW,
      waitingOn: 'UNRESOLVED_REFERENCE',
      waitingSince: NOW,
    })

    // When
    const hook = renderHook(() => useBrokenLinks('e2'))

    // Then
    await waitFor(() => expect(hook.result.current).toEqual({
      status: 'broken',
      links: ['exercise'],
    }))
  })

  it('should_notConsiderExerciseBroken_when_linkedExerciseIsTombstoned', async () => {
    // Given
    const exerciseId = '0199a1b2-c3d4-7000-8000-000000000061'
    await db.exercises.put({
      id: exerciseId,
      version: 1,
      updatedAt: NOW,
      deletedAt: NOW,
      clientUpdatedAt: null,
      data: { name: 'Bench Press' },
    })
    const data = {
      id: 'e-tomb-ex',
      occurredOn: '2026-09-23',
      bodyRegion: 'CHEST',
      severity: 1,
      relatedExerciseId: exerciseId,
    } satisfies SymptomEntryPayload
    await db.symptomEntries.put({
      id: 'e-tomb-ex',
      version: 1,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: null,
      data,
    })
    await db.outbox.put({
      entityType: 'SYMPTOM_ENTRY',
      entityId: 'e-tomb-ex',
      operation: 'UPSERT',
      baseVersion: 1,
      clientUpdatedAt: NOW,
      queuedAt: NOW,
      waitingOn: 'UNRESOLVED_REFERENCE',
      waitingSince: NOW,
    })

    // When
    const hook = renderHook(() => useBrokenLinks('e-tomb-ex'))

    // Then
    await waitFor(() => expect(hook.result.current).toEqual({
      status: 'not-accepted-yet',
      links: [],
    }))
  })

  it('should_notConsiderSessionBroken_when_linkedSessionIsTombstoned', async () => {
    // Given
    const sessionId = '0199a1b2-c3d4-7000-8000-000000000062'
    await db.workoutSessions.put({
      id: sessionId,
      version: 1,
      updatedAt: NOW,
      deletedAt: NOW,
      clientUpdatedAt: null,
      data: {},
    })
    const data = {
      id: 'e-tomb-sess',
      occurredOn: '2026-09-23',
      bodyRegion: 'KNEE_LEFT',
      severity: 1,
      relatedSessionId: sessionId,
    } satisfies SymptomEntryPayload
    await db.symptomEntries.put({
      id: 'e-tomb-sess',
      version: 1,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: null,
      data,
    })
    await db.outbox.put({
      entityType: 'SYMPTOM_ENTRY',
      entityId: 'e-tomb-sess',
      operation: 'UPSERT',
      baseVersion: 1,
      clientUpdatedAt: NOW,
      queuedAt: NOW,
      waitingOn: 'UNRESOLVED_REFERENCE',
      waitingSince: NOW,
    })

    // When
    const hook = renderHook(() => useBrokenLinks('e-tomb-sess'))

    // Then
    await waitFor(() => expect(hook.result.current).toEqual({
      status: 'not-accepted-yet',
      links: [],
    }))
  })

  it('should_notConsiderIssueBroken_when_linkedIssueIsTombstoned', async () => {
    // Given
    const issueId = '0199a1b2-c3d4-7000-8000-000000000063'
    await db.symptomIssues.put({
      id: issueId,
      version: 1,
      updatedAt: NOW,
      deletedAt: NOW,
      clientUpdatedAt: null,
      data: { id: issueId, title: 'Old knee', openedOn: '2026-09-01' },
    })
    const data = {
      id: 'e-tomb-issue',
      occurredOn: '2026-09-23',
      bodyRegion: 'KNEE_LEFT',
      severity: 1,
      issueId,
    } satisfies SymptomEntryPayload
    await db.symptomEntries.put({
      id: 'e-tomb-issue',
      version: 1,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: null,
      data,
    })
    await db.outbox.put({
      entityType: 'SYMPTOM_ENTRY',
      entityId: 'e-tomb-issue',
      operation: 'UPSERT',
      baseVersion: 1,
      clientUpdatedAt: NOW,
      queuedAt: NOW,
      waitingOn: 'UNRESOLVED_REFERENCE',
      waitingSince: NOW,
    })

    // When
    const hook = renderHook(() => useBrokenLinks('e-tomb-issue'))

    // Then
    await waitFor(() => expect(hook.result.current).toEqual({
      status: 'not-accepted-yet',
      links: [],
    }))
  })

  it('should_notConsiderSessionBroken_when_linkedSessionHasOpenConflict', async () => {
    // Given
    const sessionId = '0199a1b2-c3d4-7000-8000-000000000055'
    await db.workoutSessions.put({
      id: sessionId,
      version: 1,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: null,
      data: {},
    })
    await db.conflicts.put({
      entityType: 'WORKOUT_SESSION',
      entityId: sessionId,
      reason: 'VERSION_MISMATCH',
      operation: 'UPSERT',
      serverVersion: 2,
      serverPayload: {},
      localPayload: {},
      raisedAt: NOW,
    })
    const data = {
      id: 'e3',
      occurredOn: '2026-09-23',
      bodyRegion: 'KNEE_LEFT',
      severity: 1,
      relatedSessionId: sessionId,
    } satisfies SymptomEntryPayload
    await db.symptomEntries.put({
      id: 'e3',
      version: 1,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: null,
      data,
    })
    await db.outbox.put({
      entityType: 'SYMPTOM_ENTRY',
      entityId: 'e3',
      operation: 'UPSERT',
      baseVersion: 1,
      clientUpdatedAt: NOW,
      queuedAt: NOW,
      waitingOn: 'UNRESOLVED_REFERENCE',
      waitingSince: NOW,
    })

    // When
    const hook = renderHook(() => useBrokenLinks('e3'))

    // Then
    await waitFor(() => expect(hook.result.current).toEqual({
      status: 'not-accepted-yet',
      links: [],
    }))
  })

  it('should_nameBrokenSessionLink_when_linkedSessionIsDeadLettered', async () => {
    // Given
    const sessionId = '0199a1b2-c3d4-7000-8000-000000000063'
    await db.workoutSessions.put({
      id: sessionId,
      version: 1,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: null,
      data: {},
    })
    await db.deadLetters.add({
      entityType: 'WORKOUT_SESSION',
      entityId: sessionId,
      reason: 'MALFORMED',
      detail: 'Refused',
      raisedAt: NOW,
    })
    const data = {
      id: 'e-dead-sess',
      occurredOn: '2026-09-23',
      bodyRegion: 'KNEE_LEFT',
      severity: 1,
      relatedSessionId: sessionId,
    } satisfies SymptomEntryPayload
    await db.symptomEntries.put({
      id: 'e-dead-sess',
      version: 1,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: null,
      data,
    })
    await db.outbox.put({
      entityType: 'SYMPTOM_ENTRY',
      entityId: 'e-dead-sess',
      operation: 'UPSERT',
      baseVersion: 1,
      clientUpdatedAt: NOW,
      queuedAt: NOW,
      waitingOn: 'UNRESOLVED_REFERENCE',
      waitingSince: NOW,
    })

    // When
    const hook = renderHook(() => useBrokenLinks('e-dead-sess'))

    // Then
    await waitFor(() => expect(hook.result.current).toEqual({
      status: 'broken',
      links: ['session'],
    }))
  })

  it('should_nameBrokenIssueLink_when_linkedIssueIsMissing', async () => {
    // Given
    const missingIssueId = '0199a1b2-c3d4-7000-8000-000000000064'
    const data = {
      id: 'e-miss-issue',
      occurredOn: '2026-09-23',
      bodyRegion: 'KNEE_LEFT',
      severity: 1,
      issueId: missingIssueId,
    } satisfies SymptomEntryPayload
    await db.symptomEntries.put({
      id: 'e-miss-issue',
      version: 1,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: null,
      data,
    })
    await db.outbox.put({
      entityType: 'SYMPTOM_ENTRY',
      entityId: 'e-miss-issue',
      operation: 'UPSERT',
      baseVersion: 1,
      clientUpdatedAt: NOW,
      queuedAt: NOW,
      waitingOn: 'UNRESOLVED_REFERENCE',
      waitingSince: NOW,
    })

    // When
    const hook = renderHook(() => useBrokenLinks('e-miss-issue'))

    // Then
    await waitFor(() => expect(hook.result.current).toEqual({
      status: 'broken',
      links: ['issue'],
    }))
  })

  it('should_excludeSoftDeletedRows_when_readingEntriesAndIssues', async () => {
    // Given
    const deletedEntryData = {
      id: 'del-e',
      occurredOn: '2026-09-23',
      bodyRegion: 'KNEE_LEFT',
      severity: 1,
    } satisfies SymptomEntryPayload
    await db.symptomEntries.put({
      id: 'del-e',
      version: 1,
      updatedAt: NOW,
      deletedAt: NOW,
      clientUpdatedAt: null,
      data: deletedEntryData,
    })
    const deletedIssueData = {
      title: 'Deleted Issue',
      openedOn: '2026-09-20',
    } satisfies SymptomIssuePayload
    await db.symptomIssues.put({
      id: 'del-i',
      version: 1,
      updatedAt: NOW,
      deletedAt: NOW,
      clientUpdatedAt: null,
      data: deletedIssueData,
    })

    // When
    const entriesHook = renderHook(() => useSymptomEntries())
    const issuesHook = renderHook(() => useSymptomIssues())

    // Then
    await waitFor(() => expect(entriesHook.result.current).toEqual([]))
    await waitFor(() => expect(issuesHook.result.current).toEqual([]))
  })

  it('should_mapMirroredRowToFlatRow_includingIdAndVersion', () => {
    // Given
    const mirroredEntry = {
      id: '0199a1b2-c3d4-7000-8000-000000000001',
      version: 2,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: null,
      data: {
        occurredOn: '2026-09-23',
        bodyRegion: 'ANKLE_LEFT',
        severity: 5,
        description: 'Twisted',
      },
    }
    const mirroredIssue = {
      id: '0199a1b2-c3d4-7000-8000-000000000002',
      version: 4,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: null,
      data: {
        title: 'Ankle Sprain',
        openedOn: '2026-09-22',
        bodyRegion: 'ANKLE_LEFT',
      },
    }

    // When
    const mappedEntry = toSymptomEntryRow(mirroredEntry)
    const mappedIssue = toSymptomIssueRow(mirroredIssue)

    // Then
    expect(mappedEntry).toEqual({
      id: '0199a1b2-c3d4-7000-8000-000000000001',
      version: 2,
      updatedAt: NOW,
      occurredOn: '2026-09-23',
      bodyRegion: 'ANKLE_LEFT',
      severity: 5,
      description: 'Twisted',
    })
    expect(mappedIssue).toEqual({
      id: '0199a1b2-c3d4-7000-8000-000000000002',
      version: 4,
      updatedAt: NOW,
      title: 'Ankle Sprain',
      openedOn: '2026-09-22',
      bodyRegion: 'ANKLE_LEFT',
    })
  })
})
