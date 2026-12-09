import { QueryClient } from '@tanstack/react-query'
import { renderHook, waitFor } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import 'fake-indexeddb/auto'
import { db, type OutboxMutation, type PushableEntityType } from '../../db/schema'
import { createTestQueryClient, queryWrapper } from '../../test-utils/query'
import { useUnsyncedSessions } from './useUnsyncedSessions'

const mutation = (entityType: PushableEntityType, entityId: string): OutboxMutation => ({
  entityType,
  entityId,
  operation: 'UPSERT',
  baseVersion: null,
  clientUpdatedAt: '2026-09-11T10:00:00.000Z',
  queuedAt: '2026-09-11T10:00:00.000Z',
})

beforeEach(async () => {
  vi.restoreAllMocks()
  await db.outbox.clear()
})

describe('useUnsyncedSessions', () => {
  it('should_countOnlySessionMutations_when_theOutboxHoldsSeveralTypes', async () => {
    // given
    await db.outbox.bulkPut([
      mutation('WORKOUT_SESSION', 'session-1'),
      mutation('WORKOUT_SESSION', 'session-2'),
      mutation('ROUTINE', 'routine-1'),
    ])

    // when: the server's numbers lag exactly these rows, and nothing else in the queue
    const { result } = renderHook(() => useUnsyncedSessions(), { wrapper: queryWrapper(createTestQueryClient()) })

    // then
    await waitFor(() => expect(result.current).toBe(2))
  })

  it('should_invalidateTheStatsCache_when_theLastSessionMutationDrains', async () => {
    // given
    await db.outbox.put(mutation('WORKOUT_SESSION', 'session-1'))
    const invalidate = vi.spyOn(QueryClient.prototype, 'invalidateQueries')
    const { result } = renderHook(() => useUnsyncedSessions(), { wrapper: queryWrapper(createTestQueryClient()) })
    await waitFor(() => expect(result.current).toBe(1))

    // when: the push succeeds and the queue empties
    await db.outbox.clear()

    // then: the numbers catch up without the user pressing anything
    await waitFor(() => expect(result.current).toBe(0))
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['stats'] })
  })

  it('should_notInvalidate_when_theOutboxWasEmptyAllAlong', async () => {
    // given / when: every mount would otherwise refetch twice — once on mount, once on this
    const invalidate = vi.spyOn(QueryClient.prototype, 'invalidateQueries')
    const { result } = renderHook(() => useUnsyncedSessions(), { wrapper: queryWrapper(createTestQueryClient()) })

    // then
    await waitFor(() => expect(result.current).toBe(0))
    expect(invalidate).not.toHaveBeenCalled()
  })
})
