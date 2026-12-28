import { act, renderHook } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { db, type MirroredRow } from '../../db/schema'
import { useStrengthAfterBreak } from './useStrengthAfterBreak'

const pressDay: MirroredRow = {
  id: 'press-day', version: 1, updatedAt: '', deletedAt: null, clientUpdatedAt: null,
  data: {
    status: 'COMPLETED', performedOn: '2026-11-27',
    exercises: [{ exerciseId: 'press', sets: [{ setType: 'WORKING', completed: true, weightKg: 100, reps: 1 }] }],
  },
}

beforeEach(async () => {
  await db.open()
  await db.workoutSessions.clear()
})

describe('useStrengthAfterBreak', () => {
  it('should_startTheEstimate_when_theMinuteTickCrossesLocalMidnight', async () => {
    // Given: a heavy single twenty days before a local clock one minute short of midnight
    const intervals = vi.spyOn(globalThis, 'setInterval')
    try {
      await db.workoutSessions.put(pressDay)
      let clock = new Date(2026, 11, 17, 23, 59)
      const { result } = renderHook(() => useStrengthAfterBreak('press', () => clock))
      // NONE both before and after the mirror read, so let the read settle before the tick.
      await act(async () => { await new Promise((resolve) => setTimeout(resolve, 50)) })
      expect(result.current).toEqual({ kind: 'NONE' })

      // When: the local day turns and the minute tick fires
      clock = new Date(2026, 11, 18, 0, 1)
      const minuteTick = intervals.mock.calls.find(([, delay]) => delay === 60_000)?.[0]
      expect(minuteTick).toBeTypeOf('function')
      act(() => { (minuteTick as () => void)() })

      // Then: twenty-one days on the device's own calendar, whatever its offset from UTC
      expect(result.current).toMatchObject({ kind: 'RANGE', daysOff: 21, lowKg: 90, highKg: 100 })
    } finally {
      intervals.mockRestore()
    }
  })

  it('should_makeNoClaim_when_noExerciseIsNamed', async () => {
    // Given
    await db.workoutSessions.put(pressDay)
    // When
    const { result } = renderHook(() => useStrengthAfterBreak(null, () => new Date(2026, 11, 18, 12)))
    // Then
    await act(async () => { await new Promise((resolve) => setTimeout(resolve, 50)) })
    expect(result.current).toEqual({ kind: 'NONE' })
  })
})
