import { act, renderHook, waitFor } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { db, SYNC_META_KEY, type MirroredRow } from '../../db/schema'
import * as recovery from './recovery'
import { useRecovery } from './useRecovery'

vi.mock('./recovery', async (importOriginal) => {
  const actual = await importOriginal<typeof import('./recovery')>()
  return { ...actual, computeRecovery: vi.fn(actual.computeRecovery) }
})
const computeRecoveryCalls = () => vi.mocked(recovery.computeRecovery).mock.calls.length

const COMPLETED_AT = '2026-10-05T12:00:00Z'
const now = () => new Date('2026-10-06T12:00:00Z')
const row = (id: string, data: Record<string, unknown>): MirroredRow => ({
  id, data, version: 1, updatedAt: '', deletedAt: null, clientUpdatedAt: null,
})

beforeEach(async () => {
  await db.open()
  await db.workoutSessions.clear()
  await db.exercises.clear()
  await db.meta.clear()
})

describe('useRecovery', () => {
  it('should_recomputeFromTheMirror_when_aCompletedSessionArrives', async () => {
    // Given
    await db.exercises.put(row('press', { primaryMuscles: ['chest'] }))
    const { result } = renderHook(() => useRecovery(now))
    expect(result.current).toEqual({ status: 'LOADING' })
    await waitFor(() => expect(result.current).toMatchObject({
      status: 'READY', lastPulledAt: null, recovery: { hasRecentSession: false },
    }))
    // When
    await db.workoutSessions.put(row('session', {
      status: 'COMPLETED', performedOn: '2026-10-05', completedAt: COMPLETED_AT,
      exercises: [{ exerciseId: 'press', sets: [{ setType: 'WORKING', completed: true, rir: 1 }] }],
    }))
    // Then
    await waitFor(() => {
      const state = result.current
      expect(state.status).toBe('READY')
      if (state.status !== 'READY') return
      const chest = state.recovery.muscles.find((muscle) => muscle.muscle === 'chest')
      expect(chest?.fatigue).toBeCloseTo(0.108553813365909, 12)
      expect(state.recovery.hasRecentSession).toBe(true)
    })
  })

  it('should_ageTheEstimate_when_aMinutePassesWithoutAWrite', async () => {
    // Given: a session the screen has already read, and nothing written since
    const intervals = vi.spyOn(globalThis, 'setInterval')
    try {
      await db.exercises.put(row('press', { primaryMuscles: ['chest'] }))
      await db.workoutSessions.put(row('session', {
        status: 'COMPLETED', performedOn: '2026-10-05', completedAt: COMPLETED_AT,
        exercises: [{ exerciseId: 'press', sets: [{ setType: 'WORKING', completed: true, rir: 1 }] }],
      }))
      let clock = new Date('2026-10-05T12:00:00Z')
      const { result } = renderHook(() => useRecovery(() => clock))
      const chestFatigue = () => {
        const state = result.current
        return state.status === 'READY'
          ? state.recovery.muscles.find((muscle) => muscle.muscle === 'chest')?.fatigue : undefined
      }
      await waitFor(() => expect(chestFatigue()).toBeCloseTo(0.153518275109386, 12))

      // When: a day goes by on the device clock and the minute tick fires
      clock = new Date('2026-10-06T12:00:00Z')
      const minuteTick = intervals.mock.calls.find(([, delay]) => delay === 60_000)?.[0]
      expect(minuteTick).toBeTypeOf('function')
      act(() => { (minuteTick as () => void)() })

      // Then: the same reading the mirror would give a day later, as Android's minute tick does
      expect(chestFatigue()).toBeCloseTo(0.108553813365909, 12)
    } finally {
      intervals.mockRestore()
    }
  })

  it('should_reportTheSyncStamp_when_theMirrorHasPulled', async () => {
    // Given
    await db.meta.put({ key: SYNC_META_KEY, cursor: null, lastPulledAt: COMPLETED_AT, serverTimeOffsetMs: 0 })
    // When
    const { result } = renderHook(() => useRecovery())
    // Then
    await waitFor(() => expect(result.current).toMatchObject({ status: 'READY', lastPulledAt: COMPLETED_AT }))
  })

  it('should_ignoreTheCatalogue_when_noSessionIsLoggedYet', async () => {
    // Given: a new account, before its first pull has finished. That pull writes the catalogue in
    // chunks; a reader that re-ran and re-read the whole table for each one held the pull's write
    // transactions back, and the first-run redirect waits for the pull.
    const { result } = renderHook(() => useRecovery(now))
    await waitFor(() => expect(result.current.status).toBe('READY'))
    const before = computeRecoveryCalls()

    // When: a catalogue chunk arrives (Dexie invalidates a whole table from 50 rows a write)
    await db.exercises.bulkPut(Array.from({ length: 200 }, (_, i) => row(`catalogue-${i}`, { primaryMuscles: ['chest'] })))
    await new Promise((resolve) => setTimeout(resolve, 100))

    // Then: nothing re-ran; a logged session still reads the exercise it names
    expect(computeRecoveryCalls()).toBe(before)
    await db.workoutSessions.put(row('session', {
      status: 'COMPLETED', performedOn: '2026-10-05', completedAt: COMPLETED_AT,
      exercises: [{ exerciseId: 'catalogue-7', sets: [{ setType: 'WORKING', completed: true, rir: 1 }] }],
    }))
    await waitFor(() => {
      const state = result.current
      expect(state.status === 'READY' && state.recovery.muscles.find((muscle) => muscle.muscle === 'chest')?.fatigue)
        .toBeGreaterThan(0)
    })
  })
})
