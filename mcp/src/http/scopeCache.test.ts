import { describe, expect, it } from 'vitest'
import { ScopeCache } from './scopeCache.js'

describe('ScopeCache', () => {
  it('should_returnTheScopes_when_withinTheTtl_and_forgetThemAfter', () => {
    // given
    let now = 0
    const cache = new ScopeCache(60_000, 10, () => now)
    cache.set('k', new Set(['sessions:read']))
    // when / then
    now = 59_999
    expect(cache.get('k')).toEqual(new Set(['sessions:read']))
    now = 60_000
    expect(cache.get('k')).toBeUndefined()
    expect(cache.size).toBe(0)
  })

  it('should_forgetAnEntry_when_deleted', () => {
    const cache = new ScopeCache(60_000, 10, () => 0)
    cache.set('k', new Set())
    cache.delete('k')
    expect(cache.get('k')).toBeUndefined()
  })

  it('should_evictTheOldest_when_full', () => {
    // given: Review Focus 1
    const cache = new ScopeCache(60_000, 2, () => 0)
    cache.set('a', new Set(['x']))
    cache.set('b', new Set(['y']))
    // when
    cache.set('c', new Set(['z']))
    // then
    expect(cache.size).toBe(2)
    expect(cache.get('a')).toBeUndefined()
    expect(cache.get('c')).toEqual(new Set(['z']))
  })

  it('should_expireAtTheTokenExpiry_when_itIsSoonerThanTheTtl', () => {
    let now = 0
    const cache = new ScopeCache(60_000, 10, () => now)
    cache.set('k', new Set(['x']), 10_000)
    now = 9_999
    expect(cache.get('k')).toEqual(new Set(['x']))
    now = 10_000
    expect(cache.get('k')).toBeUndefined()
  })

  it('should_keepTheTtl_when_noExpiryIsGiven_or_itIsLater', () => {
    let now = 0
    const cache = new ScopeCache(60_000, 10, () => now)
    cache.set('a', new Set(['x']))
    cache.set('b', new Set(['y']), 3_600_000)
    now = 59_999
    expect(cache.get('a')).toBeDefined()
    expect(cache.get('b')).toBeDefined()
    now = 60_000
    expect(cache.get('a')).toBeUndefined()
    expect(cache.get('b')).toBeUndefined()
  })

  it('should_notStore_when_theExpiryIsInThePast', () => {
    const cache = new ScopeCache(60_000, 10, () => 5_000)
    cache.set('k', new Set(['x']))
    cache.set('k', new Set(['x']), 4_000)
    expect(cache.get('k')).toBeUndefined()
    expect(cache.size).toBe(0)
  })
})
