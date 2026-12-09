import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { components } from '../../api/types'
import { db } from '../../db/schema'
import { takeBatch } from '../../db/outbox'
import { symptomQueuedAt } from './ordering'
import {
  deleteIssue,
  deleteSymptom,
  removeSymptomLink,
  saveIssue,
  saveSymptom,
  saveSymptomWithNewIssue,
  setIssueResolved,
} from './writes'

type SymptomEntryPayload = components['schemas']['SymptomEntryPayload']
type SymptomIssuePayload = components['schemas']['SymptomIssuePayload']

const NOW = '2026-09-23T10:00:00.000Z'
const entry = {
  occurredOn: '2026-09-23',
  bodyRegion: 'KNEE_LEFT' as const,
  severity: 0,
} satisfies SymptomEntryPayload

beforeEach(async () => {
  await db.open()
  await Promise.all(db.tables.map((table) => table.clear()))
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(new Date(NOW))
})

afterEach(() => {
  vi.useRealTimers()
})

describe('symptom ordering helper', () => {
  it('should_retainCurrentTimestamp_when_noParentsExist', () => {
    const stamp = symptomQueuedAt(NOW, [])
    expect(stamp).toBe(NOW)
  })

  it('should_retainCurrentTimestamp_when_allParentsAreUndefined', () => {
    const stamp = symptomQueuedAt(NOW, [undefined, undefined])
    expect(stamp).toBe(NOW)
  })

  it('should_retainCurrentTimestamp_when_parentsAreOlderThanRetained', () => {
    const parent = {
      entityType: 'SYMPTOM_ISSUE' as const,
      entityId: 'issue-1',
      operation: 'UPSERT' as const,
      baseVersion: null,
      clientUpdatedAt: '2026-09-23T09:00:00.000Z',
      queuedAt: '2026-09-23T09:00:00.000Z',
    }
    const stamp = symptomQueuedAt(NOW, [parent])
    expect(stamp).toBe(NOW)
  })

  it('should_queueOneMillisecondAfterParent_when_parentSharesOrExceedsRetained', () => {
    const parent = {
      entityType: 'SYMPTOM_ISSUE' as const,
      entityId: 'issue-1',
      operation: 'UPSERT' as const,
      baseVersion: null,
      clientUpdatedAt: NOW,
      queuedAt: NOW,
    }
    const stamp = symptomQueuedAt(NOW, [parent])
    expect(Date.parse(stamp)).toBe(Date.parse(NOW) + 1)
  })
})

describe('symptom writers', () => {
  it('should_pushTheIssueFirst_when_issueAndSymptomShareOneClock', async () => {
    const issueFixture = {
      title: 'Left knee',
      openedOn: '2026-09-23',
    } satisfies SymptomIssuePayload

    const { issueId, symptomId } = await saveSymptomWithNewIssue(entry, issueFixture)
    const batch = await takeBatch(db, 2, 'push-1')

    const pairs = batch.map(({ entityType, entityId }) => [entityType, entityId])
    const expectedOrder = [['SYMPTOM_ISSUE', issueId], ['SYMPTOM_ENTRY', symptomId]]
    expect(pairs).toEqual(expectedOrder)
    expect(Date.parse(batch[1]!.queuedAt)).toBeGreaterThan(Date.parse(batch[0]!.queuedAt))
  })

  it('should_moveAnAlreadyQueuedSymptomBehindANewIssue_when_editedToLinkIt', async () => {
    const symptomId = await saveSymptom(entry)
    vi.setSystemTime(new Date('2026-09-23T10:05:00.000Z'))
    const issueFixture = {
      title: 'Left knee',
      openedOn: '2026-09-23',
    } satisfies SymptomIssuePayload
    const issueId = await saveIssue(issueFixture)

    const linkedEdit = {
      ...entry,
      id: symptomId,
      version: 0,
      issueId,
    } satisfies SymptomEntryPayload

    await saveSymptom(linkedEdit)
    const batch = await takeBatch(db, 2, 'push-2')

    const entityTypes = batch.map(({ entityType }) => entityType)
    expect(entityTypes).toEqual(['SYMPTOM_ISSUE', 'SYMPTOM_ENTRY'])
  })

  it('should_moveSymptomBehindANewSession_when_linkedToPendingSession', async () => {
    const sessionId = '0199a1b2-c3d4-7000-8000-000000000055'
    await db.outbox.put({
      entityType: 'WORKOUT_SESSION',
      entityId: sessionId,
      operation: 'UPSERT',
      baseVersion: null,
      clientUpdatedAt: '2026-09-23T10:05:00.000Z',
      queuedAt: '2026-09-23T10:05:00.000Z',
    })

    const sessionEntry = {
      ...entry,
      relatedSessionId: sessionId,
    } satisfies SymptomEntryPayload

    const symptomId = await saveSymptom(sessionEntry)
    const batch = await takeBatch(db, 2, 'push-session')

    const pairs = batch.map(({ entityType, entityId }) => [entityType, entityId])
    const expectedOrder = [['WORKOUT_SESSION', sessionId], ['SYMPTOM_ENTRY', symptomId]]
    expect(pairs).toEqual(expectedOrder)
    expect(Date.parse(batch[1]!.queuedAt)).toBeGreaterThan(Date.parse(batch[0]!.queuedAt))
  })

  it('should_dropAnUnsentIssueAndPreserveChildrenLinks_when_deleted', async () => {
    const issueFixture = {
      title: 'Left knee',
      openedOn: '2026-09-23',
    } satisfies SymptomIssuePayload

    const { issueId, symptomId } = await saveSymptomWithNewIssue(entry, issueFixture)

    await deleteIssue(issueId)

    const mirroredIssue = await db.symptomIssues.get(issueId)
    const queuedIssue = await db.outbox.get(['SYMPTOM_ISSUE', issueId])
    const mirroredChild = await db.symptomEntries.get(symptomId)
    const queuedChild = await db.outbox.get(['SYMPTOM_ENTRY', symptomId])

    expect(mirroredIssue).toBeUndefined()
    expect(queuedIssue).toBeUndefined()
    expect(mirroredChild?.data.issueId).toBe(issueId)
    expect(queuedChild?.payload).toMatchObject({ issueId })
  })

  it('should_preserveChildrenLinks_when_aSyncedIssueIsDeleted', async () => {
    const issueFixture = {
      title: 'Left knee',
      openedOn: '2026-09-23',
    } satisfies SymptomIssuePayload

    const issueId = await saveIssue(issueFixture)
    await db.outbox.delete(['SYMPTOM_ISSUE', issueId])
    await db.symptomIssues.update(issueId, { version: 3 })

    const linkedEntry = {
      ...entry,
      issueId,
    } satisfies SymptomEntryPayload
    const symptomId = await saveSymptom(linkedEntry)

    await deleteIssue(issueId)

    const mirroredChild = await db.symptomEntries.get(symptomId)
    const queuedChild = await db.outbox.get(['SYMPTOM_ENTRY', symptomId])
    const queuedIssue = await db.outbox.get(['SYMPTOM_ISSUE', issueId])

    expect(mirroredChild?.data.issueId).toBe(issueId)
    expect(queuedChild?.payload).toMatchObject({ issueId })
    expect(queuedIssue?.operation).toBe('DELETE')
    expect(queuedIssue?.baseVersion).toBe(3)
  })

  it('should_dropAnUnsentSymptom_when_deleted', async () => {
    const symptomId = await saveSymptom(entry)
    await deleteSymptom(symptomId)

    const mirroredSymptom = await db.symptomEntries.get(symptomId)
    const queuedSymptom = await db.outbox.get(['SYMPTOM_ENTRY', symptomId])

    expect(mirroredSymptom).toBeUndefined()
    expect(queuedSymptom).toBeUndefined()
  })

  it('should_queueDeleteForSyncedSymptom_when_deleted', async () => {
    const symptomId = await saveSymptom(entry)
    await db.outbox.delete(['SYMPTOM_ENTRY', symptomId])
    await db.symptomEntries.update(symptomId, { version: 2 })

    await deleteSymptom(symptomId)

    const mirroredSymptom = await db.symptomEntries.get(symptomId)
    const queuedSymptom = await db.outbox.get(['SYMPTOM_ENTRY', symptomId])

    expect(mirroredSymptom).toBeUndefined()
    expect(queuedSymptom?.operation).toBe('DELETE')
    expect(queuedSymptom?.baseVersion).toBe(2)
  })

  it('should_updateResolutionDate_when_setIssueResolvedCalled', async () => {
    const issueFixture = {
      title: 'Left knee',
      openedOn: '2026-09-23',
    } satisfies SymptomIssuePayload

    const issueId = await saveIssue(issueFixture)
    await setIssueResolved(issueId, '2026-09-25')

    const mirrored = await db.symptomIssues.get(issueId)
    const queued = await db.outbox.get(['SYMPTOM_ISSUE', issueId])

    expect(mirrored?.data.resolvedOn).toBe('2026-09-25')
    expect(queued?.payload).toMatchObject({ resolvedOn: '2026-09-25' })
  })

  it('should_clearResolutionDate_when_setIssueResolvedCalledWithNull', async () => {
    const issueFixture = {
      title: 'Left knee',
      openedOn: '2026-09-23',
      resolvedOn: '2026-09-25',
    } satisfies SymptomIssuePayload

    const issueId = await saveIssue(issueFixture)
    await setIssueResolved(issueId, null)

    const mirrored = await db.symptomIssues.get(issueId)
    const queued = await db.outbox.get(['SYMPTOM_ISSUE', issueId])

    expect(mirrored?.data.resolvedOn).toBeNull()
    expect(queued?.payload).toMatchObject({ resolvedOn: null })
  })

  it('should_throw_when_setIssueResolvedTargetDoesNotExist', async () => {
    const missingId = '0199a1b2-c3d4-7000-8000-000000000099'
    await expect(setIssueResolved(missingId, '2026-09-25')).rejects.toThrow(
      'No local issue ' + missingId,
    )
  })

  it('should_throw_when_editingNonExistentSymptomOrIssue', async () => {
    const missingSymptom = {
      ...entry,
      id: '0199a1b2-c3d4-7000-8000-000000000099',
      version: 0,
    } satisfies SymptomEntryPayload

    const missingIssue = {
      title: 'Knee',
      openedOn: '2026-09-23',
      id: '0199a1b2-c3d4-7000-8000-000000000099',
      version: 0,
    } satisfies SymptomIssuePayload

    await expect(saveSymptom(missingSymptom)).rejects.toThrow(
      'No local symptom 0199a1b2-c3d4-7000-8000-000000000099',
    )
    await expect(saveIssue(missingIssue)).rejects.toThrow(
      'No local issue 0199a1b2-c3d4-7000-8000-000000000099',
    )
  })

  it('should_rejectSaveSymptomWithNewIssue_when_entryAlreadyNamesAnIssue', async () => {
    const invalidEntry = {
      ...entry,
      issueId: '0199a1b2-c3d4-7000-8000-000000000099',
    } satisfies SymptomEntryPayload

    const issueFixture = {
      title: 'Knee',
      openedOn: '2026-09-23',
    } satisfies SymptomIssuePayload

    await expect(saveSymptomWithNewIssue(invalidEntry, issueFixture)).rejects.toThrow(
      'Entry already names an issue',
    )
  })

  it('should_rejectAndWriteNothing_when_severityExceedsMaximum', async () => {
    // Given an entry with severity outside the valid 0..10 bounds

    // When
    await expect(saveSymptom({ ...entry, severity: 11 })).rejects.toThrow()

    // Then
    expect(await db.symptomEntries.count()).toBe(0)
    expect(await db.outbox.count()).toBe(0)
  })

  it('should_queueUpsertWithBaseVersion_when_editingSyncedSymptom', async () => {
    // Given a mirrored symptom row and an empty outbox
    const id = '0199a1b2-c3d4-7000-8000-000000000077'
    await db.symptomEntries.put({
      id,
      version: 3,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: null,
      data: { ...entry },
    })

    // When
    await saveSymptom({ ...entry, id, version: 3 })

    // Then
    const queued = await db.outbox.get(['SYMPTOM_ENTRY', id])
    expect(queued?.operation).toBe('UPSERT')
    expect(queued?.baseVersion).toBe(3)
  })

  it('should_rewriteTheQueuedPayload_when_aBrokenIssueLinkIsRemoved', async () => {
    // Given
    const symptomId = await saveSymptom({
      ...entry,
      issueId: '0199a1b2-c3d4-7000-8000-000000000099',
    })
    await db.outbox.update(['SYMPTOM_ENTRY', symptomId], {
      waitingOn: 'UNRESOLVED_REFERENCE',
      waitingSince: NOW,
    })

    // When
    await removeSymptomLink(symptomId, 'issue')

    // Then: editing repairs both copies and clears the waiting marker through mergeMutation.
    expect((await db.symptomEntries.get(symptomId))?.data.issueId).toBeNull()
    const queued = await db.outbox.get(['SYMPTOM_ENTRY', symptomId])
    expect(queued?.payload).toMatchObject({ issueId: null })
    expect(queued?.waitingOn).toBeUndefined()
    expect((await takeBatch(db, 1, 'push-repaired'))[0]?.entityId).toBe(symptomId)
  })

  it('should_removeSessionLink_when_requested', async () => {
    const symptomId = await saveSymptom({
      ...entry,
      relatedSessionId: '0199a1b2-c3d4-7000-8000-000000000055',
    })
    await removeSymptomLink(symptomId, 'session')
    expect((await db.symptomEntries.get(symptomId))?.data.relatedSessionId).toBeNull()
  })

  it('should_removeExerciseLink_when_requested', async () => {
    const symptomId = await saveSymptom({
      ...entry,
      relatedExerciseId: '0199a1b2-c3d4-7000-8000-000000000066',
    })
    await removeSymptomLink(symptomId, 'exercise')
    expect((await db.symptomEntries.get(symptomId))?.data.relatedExerciseId).toBeNull()
  })

  it('should_throw_when_removeSymptomLinkTargetDoesNotExist', async () => {
    const missingId = '0199a1b2-c3d4-7000-8000-000000000099'
    await expect(removeSymptomLink(missingId, 'issue')).rejects.toThrow(
      'No local symptom ' + missingId,
    )
  })
})

describe('contract/symptom-writes.json', () => {
  const cases = JSON.parse(readFileSync(
    join(import.meta.dirname, '../../../../contract/symptom-writes.json'), 'utf8',
  )) as {
    removeSymptomLink: { name: string; link: 'session' | 'exercise' | 'issue'; expected: string }[]
    symptomQueuedAt: { name: string; retained: string; parents: (string | null)[]; expected: string }[]
  }

  it.each(cases.removeSymptomLink)('removeSymptomLink: $name', async ({ link, expected }) => {
    // Given: an entry that carries all three links
    const links = {
      relatedSessionId: '0199a1b2-c3d4-7000-8000-000000000055',
      relatedExerciseId: '0199a1b2-c3d4-7000-8000-000000000066',
      issueId: '0199a1b2-c3d4-7000-8000-000000000077',
    }
    const id = await saveSymptom({ ...entry, ...links })

    // When
    await removeSymptomLink(id, link)

    // Then: exactly the named field is cleared
    const data = (await db.symptomEntries.get(id))!.data
    const cleared = Object.entries(links).filter(([key]) => data[key] === null).map(([key]) => key)
    expect(cleared).toEqual([expected])
  })

  it.each(cases.symptomQueuedAt)('symptomQueuedAt: $name', ({ retained, parents, expected }) => {
    // When / Then: an unsent parent is a row; a parent with nothing queued is undefined
    const rows = parents.map((queuedAt) => queuedAt === null ? undefined : { queuedAt } as never)
    expect(symptomQueuedAt(retained, rows)).toBe(expected)
  })
})
