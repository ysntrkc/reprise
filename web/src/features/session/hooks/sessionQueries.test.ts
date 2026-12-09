import { beforeEach, describe, expect, it } from 'vitest'
import { renderHook, waitFor } from '@testing-library/react'
import { db as sharedDb, RepriseDb } from '../../../db/schema'
import { sessionDetail, useSessionDetail } from './useSessionDetail'

let db: RepriseDb

beforeEach(async () => {
  db = new RepriseDb(`test-${crypto.randomUUID()}`)
  await db.open()
})

async function put(id: string, performedOn: string, status: 'DRAFT' | 'COMPLETED') {
  await db.workoutSessions.put({
    id,
    version: 0,
    updatedAt: `${performedOn}T10:00:00Z`,
    deletedAt: null,
    clientUpdatedAt: null,
    data: { performedOn, status, exercises: [] },
  })
}

// The `sessionHistory` ordering coverage that used to live here (newest-first, draft pinning,
// tie-break by id) moved to `toHistory`'s tests in `history.test.ts` — `useSessionHistory` now
// delegates to `toHistory`, which owns the ordering, rather than sorting `MirroredRow[]` itself.

describe('sessionDetail', () => {
  it('should_answerTheRow_when_theSessionIsMirrored', async () => {
    // given
    await put('a', '2026-08-20', 'COMPLETED')

    // when
    const detail = await sessionDetail(db, 'a')

    // then
    expect(detail?.id).toBe('a')
  })

  it('should_answerNull_when_theSessionIsNotMirrored', async () => {
    // given
    const unknownId = crypto.randomUUID()

    // when
    const detail = await sessionDetail(db, unknownId)

    // then: null, not undefined — undefined is reserved for "the read has not resolved yet"
    expect(detail).toBeNull()
  })
})

/**
 * `useSessionDetail` wraps `sessionDetail` in `useLiveQuery` over the module-level `db`
 * singleton, so it needs its own coverage: `sessionDetail` alone cannot prove the hook reports
 * `undefined` (not `null`) before the first emission — `useLiveQuery` itself uses `undefined` to
 * mean "no result yet", so the hook must not also use it to mean "resolved, and not mirrored".
 */
describe('useSessionDetail', () => {
  beforeEach(async () => {
    await sharedDb.workoutSessions.clear()
    await sharedDb.workoutSessions.put({
      id: 'a',
      version: 0,
      updatedAt: '2026-08-20T10:00:00Z',
      deletedAt: null,
      clientUpdatedAt: null,
      data: { performedOn: '2026-08-20', status: 'COMPLETED', exercises: [] },
    })
  })

  it('should_reportUndefined_when_theReadHasNotResolvedYet', () => {
    // given: nothing awaited yet — the very first render happens before the IndexedDB read settles

    // when
    const { result } = renderHook(() => useSessionDetail('a'))

    // then: undefined, not null — a caller must show a spinner here, not "no such session"
    expect(result.current).toBeUndefined()
  })

  it('should_resolveToTheRow_when_theSessionIsMirrored', async () => {
    // given: the session mirrored by the enclosing beforeEach

    // when
    const { result } = renderHook(() => useSessionDetail('a'))

    // then
    await waitFor(() => expect(result.current?.id).toBe('a'))
  })

  it('should_resolveToNull_when_theSessionIsNotMirrored', async () => {
    // given
    const unknownId = crypto.randomUUID()

    // when
    const { result } = renderHook(() => useSessionDetail(unknownId))

    // then: resolved-and-absent is reachable and distinct from the pending `undefined` above
    await waitFor(() => expect(result.current).toBeNull())
  })

  it('should_reportUndefined_when_noIdIsGiven', async () => {
    // given: no id to look up yet, e.g. before a route param resolves — there is nothing to
    // report as missing because nothing was searched

    // when
    const { result } = renderHook(() => useSessionDetail(undefined))

    // then: stays undefined, the same "keep waiting" signal as the not-yet-resolved case above
    await waitFor(() => expect(result.current).toBeUndefined())
  })
})
