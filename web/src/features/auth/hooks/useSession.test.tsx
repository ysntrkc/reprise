import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { renderHook, waitFor } from '@testing-library/react'
import { db, SESSION_KEY } from '../../../db/schema'
import { useSession } from './useSession'

beforeEach(async () => {
  await db.session.clear()
})

afterEach(async () => {
  await db.session.clear()
})

describe('useSession', () => {
  it('should_reportLoading_when_theSessionReadHasNotResolvedYet', () => {
    // given: nothing seeded yet — the very first render happens before the IndexedDB read settles

    // when
    const { result } = renderHook(() => useSession())

    // then: the hook must not claim an answer before it has one
    expect(result.current.loading).toBe(true)
    expect(result.current.user).toBeNull()
  })

  it('should_reportTheUser_when_aSessionRecordExists', async () => {
    // given
    await db.session.put({ key: SESSION_KEY, user: { id: 'u1' }, accessToken: 'a', refreshToken: 'r' })

    // when
    const { result } = renderHook(() => useSession())

    // then
    await waitFor(() => expect(result.current.loading).toBe(false))
    expect(result.current.user).toEqual({ id: 'u1' })
  })

  it('should_reportNullUser_when_nobodyIsSignedIn', async () => {
    // given: no session row in the table

    // when
    const { result } = renderHook(() => useSession())

    // then
    await waitFor(() => expect(result.current.loading).toBe(false))
    expect(result.current.user).toBeNull()
  })

  it('should_reflectTheNewSession_when_theUnderlyingRecordChanges', async () => {
    // given: the hook is already mounted with nobody signed in
    const { result } = renderHook(() => useSession())
    await waitFor(() => expect(result.current.loading).toBe(false))
    expect(result.current.user).toBeNull()

    // when: a sign-in writes a session row behind the hook's back
    await db.session.put({ key: SESSION_KEY, user: { id: 'u2' }, accessToken: 'a', refreshToken: 'r' })

    // then: the live query pushes the update through without a remount
    await waitFor(() => expect(result.current.user).toEqual({ id: 'u2' }))
  })
})
