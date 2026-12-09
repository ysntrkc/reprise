import { describe, expect, it, afterEach, vi } from 'vitest'
import { uuidv7 } from './uuidv7'

const CANONICAL = /^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/

describe('uuidv7', () => {
  afterEach(() => {
    vi.useRealTimers()
  })

  it('should_carryVersion7AndTheRfcVariant_when_generated', () => {
    // given / when
    const id = uuidv7()

    // then: the regex pins the version nibble to 7 and the variant nibble to 8..b
    expect(id).toMatch(CANONICAL)
  })

  it('should_sortInCreationOrder_when_twoIdsShareAMillisecond', () => {
    // given: time frozen, so both ids carry an identical 48-bit timestamp and only the
    // monotonic counter can separate them. Without the counter this is a coin flip.
    vi.useFakeTimers()
    vi.setSystemTime(new Date('2026-08-26T10:00:00.000Z'))

    // when
    const ids = Array.from({ length: 100 }, () => uuidv7())

    // then
    expect([...ids].sort()).toEqual(ids)
  })

  it('should_stayStrictlyIncreasingAndUnique_when_theCounterOverflowsWithinAMillisecond', () => {
    // given: time frozen, so 4096 ids exhaust the 12-bit counter (0..4095) and the next one
    // must borrow from the following millisecond rather than repeat or go backwards.
    vi.useFakeTimers()
    vi.setSystemTime(new Date('2026-08-26T10:00:00.000Z'))

    // when
    const ids = Array.from({ length: 5000 }, () => uuidv7())

    // then: strictly increasing, not merely non-decreasing, across the rollover
    for (let i = 1; i < ids.length; i++) {
      expect(ids[i]! > ids[i - 1]!).toBe(true)
    }
    expect(new Set(ids).size).toBe(ids.length)
  })

  it('should_sortByTime_when_idsAreGeneratedInDifferentMilliseconds', () => {
    // given
    vi.useFakeTimers()
    vi.setSystemTime(new Date('2026-08-26T10:00:00.000Z'))
    const earlier = uuidv7()

    // when
    vi.setSystemTime(new Date('2026-08-26T10:00:00.001Z'))
    const later = uuidv7()

    // then
    expect(earlier < later).toBe(true)
  })

  it('should_notRepeat_when_generatedManyTimes', () => {
    // given / when
    const ids = new Set(Array.from({ length: 10_000 }, () => uuidv7()))

    // then
    expect(ids.size).toBe(10_000)
  })
})
