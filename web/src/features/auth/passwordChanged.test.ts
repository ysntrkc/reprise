import { afterEach, describe, expect, it, vi } from 'vitest'
import { clearPasswordChanged, markPasswordChanged, peekPasswordChanged } from './passwordChanged'

afterEach(() => {
  clearPasswordChanged()
  sessionStorage.clear()
  vi.restoreAllMocks()
})

describe('password changed flag', () => {
  it('should_returnTrue_when_marked', () => {
    // given
    markPasswordChanged()

    // when / then
    expect(peekPasswordChanged()).toBe(true)
  })

  it('should_returnFalse_when_cleared', () => {
    // given
    markPasswordChanged()

    // when
    clearPasswordChanged()

    // then
    expect(peekPasswordChanged()).toBe(false)
  })

  it('should_preserveFlagInMemory_when_storageThrows', () => {
    // given
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => { throw new Error('private mode') })
    vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => { throw new Error('private mode') })
    vi.spyOn(Storage.prototype, 'removeItem').mockImplementation(() => { throw new Error('private mode') })

    // when
    markPasswordChanged()

    // then
    expect(peekPasswordChanged()).toBe(true)

    // when
    clearPasswordChanged()

    // then
    expect(peekPasswordChanged()).toBe(false)
  })
})
