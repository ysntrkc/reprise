import { beforeEach, describe, expect, it, vi } from 'vitest'
import { RepriseDb, SYNC_META_KEY } from './schema'
import { clearSyncFailure, recordSyncFailure, runSync } from './sync'
import type { ApiClient } from '../api/client'

let db: RepriseDb

beforeEach(async () => {
  db = new RepriseDb(`test-${crypto.randomUUID()}`)
  await db.open()
})

describe('recordSyncFailure', () => {
  it('should_storeTheReasonAndTheInstant_when_aSyncFails', async () => {
    // given / when
    await recordSyncFailure(db, 'Failed to fetch', '2026-08-28T10:00:00Z')

    // then
    const meta = await db.meta.get(SYNC_META_KEY)
    expect(meta?.lastSyncFailedAt).toBe('2026-08-28T10:00:00Z')
    expect(meta?.lastSyncError).toBe('Failed to fetch')
  })

  it('should_keepTheCursor_when_recordingAFailure', async () => {
    // given: a whole-record put that re-lists only the fields it owns erases the rest — the same
    // trap `writeCursor` and `clientId` both spread around.
    await db.meta.put({
      key: SYNC_META_KEY,
      cursor: 'abc',
      lastPulledAt: '2026-08-28T09:00:00Z',
      serverTimeOffsetMs: 12,
    })

    // when
    await recordSyncFailure(db, 'Failed to fetch', '2026-08-28T10:00:00Z')

    // then
    const meta = await db.meta.get(SYNC_META_KEY)
    expect(meta?.cursor).toBe('abc')
    expect(meta?.serverTimeOffsetMs).toBe(12)
  })

  it('should_clearThePreviousFailure_when_clearSyncFailureRuns', async () => {
    // given: recorded, not retained — a stale error beside a fresh lastPulledAt is a second way to
    // mislead the user about freshness, the exact fault this exists to fix.
    await recordSyncFailure(db, 'Failed to fetch', '2026-08-28T10:00:00Z')

    // when
    await clearSyncFailure(db)

    // then
    const meta = await db.meta.get(SYNC_META_KEY)
    expect(meta?.lastSyncFailedAt ?? null).toBeNull()
    expect(meta?.lastSyncError ?? null).toBeNull()
  })
})

describe('runSync clearing a recorded failure', () => {
  it('should_clearTheRecordedFailure_when_aLaterRunSyncSucceeds', async () => {
    // given: a meta row that already carries a recorded failure, and an api on which push (empty
    // outbox, so no request) and pull both succeed. This drives runSync itself rather than calling
    // clearSyncFailure directly: deleting the `clearSyncFailure` call from runSync would leave the
    // stale error sitting beside a fresh lastPulledAt, which is exactly what this asserts against.
    await db.meta.put({
      key: SYNC_META_KEY,
      cursor: null,
      lastPulledAt: null,
      serverTimeOffsetMs: 0,
      lastSyncFailedAt: '2026-08-28T10:00:00Z',
      lastSyncError: 'Failed to fetch',
    })
    const api = {
      request: vi.fn(() =>
        Promise.resolve({
          changes: [],
          deletions: [],
          nextCursor: 'C1',
          hasMore: false,
          serverTime: '2026-08-28T11:00:00Z',
        }),
      ),
    } as unknown as ApiClient

    // when
    await runSync(db, api)

    // then
    const meta = await db.meta.get(SYNC_META_KEY)
    expect(meta?.lastSyncFailedAt ?? null).toBeNull()
    expect(meta?.lastSyncError ?? null).toBeNull()
    expect(meta?.lastPulledAt).not.toBeNull()
  })
})
