import { describe, expect, it } from 'vitest'
import { ConcurrencyGate, RateLimiter } from './limits.js'

describe('ConcurrencyGate', () => {
  it('should_refuseTheNextEntry_when_full_and_acceptAgainAfterLeave', () => {
    // given
    const gate = new ConcurrencyGate(2)
    // when / then
    expect(gate.tryEnter()).toBe(true)
    expect(gate.tryEnter()).toBe(true)
    expect(gate.tryEnter()).toBe(false)
    gate.leave()
    expect(gate.inFlight).toBe(1)
    expect(gate.tryEnter()).toBe(true)
  })
})

describe('RateLimiter', () => {
  it('should_allowUpToTheLimit_and_reportSecondsUntilReset_when_exceeded', () => {
    // given
    let now = 1_000_000
    const limiter = new RateLimiter(3, 60_000, 10, () => now)
    // when
    const results = [limiter.hit('a'), limiter.hit('a'), limiter.hit('a'), limiter.hit('a')]
    // then
    expect(results.slice(0, 3)).toEqual([0, 0, 0])
    expect(results[3]).toBe(60)
    now += 59_500
    expect(limiter.hit('a')).toBe(1)
    now += 500
    expect(limiter.hit('a')).toBe(0)
  })

  it('should_countKeysSeparately_when_twoKeysAreUsed', () => {
    const limiter = new RateLimiter(1, 60_000, 10, () => 0)
    expect(limiter.hit('a')).toBe(0)
    expect(limiter.hit('b')).toBe(0)
    expect(limiter.hit('a')).toBeGreaterThan(0)
  })

  it('should_stayBounded_when_aFloodOfDistinctKeysArrives', () => {
    // given: Review Focus 1 — every invalid token is a new key
    const limiter = new RateLimiter(60, 60_000, 1024, () => 0)
    // when
    for (let i = 0; i < 5000; i++) limiter.hit(`key-${String(i)}`)
    // then
    expect(limiter.size).toBeLessThanOrEqual(1024)
  })
})
