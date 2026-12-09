import { afterEach, describe, expect, it, vi } from 'vitest'
import { readLocal, writeLocal } from './storage'

afterEach(() => {
  vi.restoreAllMocks()
  localStorage.clear()
})

describe('readLocal', () => {
  it('should_returnTheStoredValue_when_present', () => {
    localStorage.setItem('reprise.test', 'chalk')
    expect(readLocal('reprise.test')).toBe('chalk')
  })

  it('should_returnNull_when_absent', () => {
    expect(readLocal('reprise.missing')).toBeNull()
  })

  it('should_returnNull_when_storageThrows', () => {
    // Given storage that throws on read — Safari private mode, blocked site data
    vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => {
      throw new DOMException('The operation is insecure.', 'SecurityError')
    })
    // When read / Then it degrades to "not remembered", never to a crash
    expect(readLocal('reprise.test')).toBeNull()
  })
})

describe('writeLocal', () => {
  it('should_persistAndReportSuccess_when_storageWorks', () => {
    expect(writeLocal('reprise.test', 'late')).toBe(true)
    expect(localStorage.getItem('reprise.test')).toBe('late')
  })

  it('should_reportFailure_when_storageThrows', () => {
    // Given storage that throws on write — quota exceeded, or blocked site data
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new DOMException('QuotaExceededError', 'QuotaExceededError')
    })
    // When written / Then the caller learns it was not kept, and nothing throws
    expect(writeLocal('reprise.test', 'late')).toBe(false)
  })
})
