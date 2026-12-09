import { beforeEach, describe, expect, it, vi } from 'vitest'
import { elapsedSeconds, readHoldTimer, writeHoldTimer } from './holdTimer'

beforeEach(() => localStorage.clear())

describe('hold timer', () => {
  it('should_deriveWholeSecondsFromStoredInstant_when_reloadedAfterLock', () => {
    // Given / When
    writeHoldTimer(localStorage, { setId: 's', startedAt: 1000 })
    const timer = readHoldTimer(localStorage, ['s'])!
    // Then
    expect(timer).toEqual({ setId: 's', startedAt: 1000 })
    expect(elapsedSeconds(timer, 62500)).toBe(61)
    expect(elapsedSeconds(timer, 500)).toBe(0)
    expect(elapsedSeconds(null, 10000)).toBe(0)
    writeHoldTimer(localStorage, null)
    expect(localStorage.getItem('reprise.holdTimer')).toBeNull()
  })

  it('should_discardStaleOrCorruptState_when_setNoLongerExists', () => {
    // Given / When / Then
    for (const raw of ['garbage', '{}', '{"setId":"s","startedAt":"bad"}', '{"setId":"gone","startedAt":1000}']) {
      localStorage.setItem('reprise.holdTimer', raw)
      expect(readHoldTimer(localStorage, ['s'])).toBeNull()
      expect(localStorage.getItem('reprise.holdTimer')).toBeNull()
    }
  })

  it('should_degradeToMemoryOnly_when_storageThrows', () => {
    // Given
    const storage = { getItem: vi.fn(() => { throw new Error('blocked') }), setItem: vi.fn(() => { throw new Error('blocked') }), removeItem: vi.fn(() => { throw new Error('blocked') }) }
    // When / Then
    expect(readHoldTimer(storage, ['s'])).toBeNull()
    expect(() => writeHoldTimer(storage, { setId: 's', startedAt: 1 })).not.toThrow()
    expect(() => writeHoldTimer(storage, null)).not.toThrow()
  })
})
