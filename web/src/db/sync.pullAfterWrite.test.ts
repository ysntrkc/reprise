import { beforeEach, describe, expect, it, vi } from 'vitest'
import { RepriseDb, SYNC_META_KEY } from './schema'
import { pullAfterWrite, runSync } from './sync'
import type { ApiClient } from '../api/client'

let db: RepriseDb

const emptyPage = (cursor: string) => ({
  changes: [],
  deletions: [],
  nextCursor: cursor,
  hasMore: false,
  serverTime: '2026-08-28T10:00:00Z',
})

beforeEach(async () => {
  db = new RepriseDb(`test-${crypto.randomUUID()}`)
  await db.open()
})

describe('pullAfterWrite', () => {
  it('should_pullTheMirror_when_theSyncMutexIsFree', async () => {
    // given: an empty outbox, so push sends nothing and the run is a bare pull.
    const api = { request: vi.fn().mockResolvedValue(emptyPage('C1')) } as unknown as ApiClient

    // when
    await pullAfterWrite(db, api)

    // then: the pull ran and stamped the cursor — the new row's read path is live-query over this.
    expect((await db.meta.get(SYNC_META_KEY))?.cursor).toBe('C1')
  })

  it('should_waitForTheInFlightRunThenPullAgain_when_theMutexIsHeldAtFirst', async () => {
    // given: a poll is already mid-run and holding the mutex — its pull request is gated open.
    let releaseInFlight = (): void => {}
    const gate = new Promise<void>((resolve) => { releaseInFlight = resolve })
    const inFlightRequest = vi.fn(async () => { await gate; return emptyPage('POLL') })
    const inFlightApi = { request: inFlightRequest } as unknown as ApiClient
    const inFlight = runSync(db, inFlightApi)
    await vi.waitFor(() => expect(inFlightRequest).toHaveBeenCalled())

    const ourRequest = vi.fn().mockResolvedValue(emptyPage('OURS'))
    const ourApi = { request: ourRequest } as unknown as ApiClient

    // when: pullAfterWrite starts while the mutex is held, then the in-flight run completes
    const pending = pullAfterWrite(db, ourApi)
    await Promise.resolve()
    releaseInFlight()
    await inFlight
    await pending

    // then: it did not give up on the null return — it took its own turn once the mutex cleared.
    expect(ourRequest).toHaveBeenCalled()
    expect((await db.meta.get(SYNC_META_KEY))?.cursor).toBe('OURS')
  })

  it('should_recordTheFailureAndResolve_when_thePullRejects', async () => {
    // given: the pull fails (network dropped, 500). This must NOT surface as the write's failure —
    // the row is already saved server-side — so pullAfterWrite records it the way the sync loop
    // does and resolves normally.
    const api = { request: vi.fn().mockRejectedValue(new Error('Failed to fetch')) } as unknown as ApiClient

    // when / then: resolves, never rejects
    await expect(pullAfterWrite(db, api)).resolves.toBeUndefined()

    // and the failure is visible to the settings screen
    const meta = await db.meta.get(SYNC_META_KEY)
    expect(meta?.lastSyncError).toBe('Failed to fetch')
    expect(meta?.lastSyncFailedAt).not.toBeNull()
  })
})
