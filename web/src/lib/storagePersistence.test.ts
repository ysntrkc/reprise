import { afterEach, describe, expect, it, vi } from 'vitest'
import { renderHook } from '@testing-library/react'
import { ensurePersistentStorage, readStorageStatus, usePersistentStorage } from './storagePersistence'

function stubStorage(storage: unknown) {
  vi.stubGlobal('navigator', { ...navigator, storage })
}

afterEach(() => vi.unstubAllGlobals())

describe('ensurePersistentStorage', () => {
  it('should_returnUnsupported_when_navigatorHasNoStorage', async () => {
    // given
    stubStorage(undefined)

    // when / then
    expect(await ensurePersistentStorage()).toBe('unsupported')
  })

  it('should_returnUnsupported_when_persistIsMissing', async () => {
    stubStorage({ persisted: vi.fn() })

    expect(await ensurePersistentStorage()).toBe('unsupported')
  })

  it('should_notAskAgain_when_storageIsAlreadyPersisted', async () => {
    // given
    const persist = vi.fn()
    stubStorage({ persisted: vi.fn().mockResolvedValue(true), persist })

    // when / then
    expect(await ensurePersistentStorage()).toBe('persisted')
    expect(persist).not.toHaveBeenCalled()
  })

  it('should_askOnce_when_storageIsNotPersisted', async () => {
    // given
    const persist = vi.fn().mockResolvedValue(false)
    stubStorage({ persisted: vi.fn().mockResolvedValue(false), persist })

    // when / then
    expect(await ensurePersistentStorage()).toBe('not-persisted')
    expect(persist).toHaveBeenCalledTimes(1)
  })

  it('should_returnPersisted_when_theBrowserGrantsTheRequest', async () => {
    stubStorage({ persisted: vi.fn().mockResolvedValue(false), persist: vi.fn().mockResolvedValue(true) })

    expect(await ensurePersistentStorage()).toBe('persisted')
  })

  it('should_notThrow_when_theBrowserRejects', async () => {
    // given: Safari can reject the call in a private window
    stubStorage({ persisted: vi.fn().mockRejectedValue(new Error('denied')), persist: vi.fn() })

    // when / then
    expect(await ensurePersistentStorage()).toBe('not-persisted')
  })
})

describe('usePersistentStorage', () => {
  it('should_askOncePerLaunch_when_signedIn', async () => {
    // given
    const persisted = vi.fn().mockResolvedValue(false)
    stubStorage({ persisted, persist: vi.fn().mockResolvedValue(true) })

    // when: the session re-renders the app without signing out
    const { rerender } = renderHook(({ signedIn }) => usePersistentStorage(signedIn), { initialProps: { signedIn: true } })
    rerender({ signedIn: true })

    // then
    await vi.waitFor(() => expect(persisted).toHaveBeenCalledTimes(1))
  })

  it('should_notAsk_when_signedOut', () => {
    // given
    const persisted = vi.fn()
    stubStorage({ persisted, persist: vi.fn() })

    // when
    renderHook(() => usePersistentStorage(false))

    // then
    expect(persisted).not.toHaveBeenCalled()
  })
})

describe('readStorageStatus', () => {
  it('should_readWithoutAsking_when_storageIsNotPersisted', async () => {
    // given
    const persist = vi.fn()
    stubStorage({ persisted: vi.fn().mockResolvedValue(false), persist })

    // when / then
    expect(await readStorageStatus()).toBe('not-persisted')
    expect(persist).not.toHaveBeenCalled()
  })

  it('should_returnUnsupported_when_navigatorHasNoStorage', async () => {
    stubStorage(undefined)

    expect(await readStorageStatus()).toBe('unsupported')
  })
})
