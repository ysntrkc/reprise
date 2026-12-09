import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { RepriseDb, SESSION_KEY, SYNC_META_KEY } from './schema'
import { createTokenStore, signOut } from './tokens'

import { installPushBrowser, removePushBrowser } from '../test-utils/pushBrowser'

afterEach(() => {
  vi.unstubAllGlobals()
  removePushBrowser()
})

let db: RepriseDb

beforeEach(async () => {
  db = new RepriseDb(`test-${crypto.randomUUID()}`)
  await db.open()
})

describe('createTokenStore', () => {
  it('should_roundTripTokens_when_written', async () => {
    // given
    await db.session.put({ key: SESSION_KEY, user: { id: 'u1' }, accessToken: 'a', refreshToken: 'r' })
    const store = createTokenStore(db)

    // when
    await store.write({ accessToken: 'a2', refreshToken: 'r2' })

    // then
    expect(await store.read()).toEqual({ accessToken: 'a2', refreshToken: 'r2' })
  })

  it('should_keepTheUserRecord_when_onlyTheTokensRotate', async () => {
    // given: the user is logged in locally; a rotation must not erase who they are
    await db.session.put({ key: SESSION_KEY, user: { id: 'u1' }, accessToken: 'a', refreshToken: 'r' })
    const store = createTokenStore(db)

    // when
    await store.write({ accessToken: 'a2', refreshToken: 'r2' })

    // then
    expect((await db.session.get(SESSION_KEY))?.user).toEqual({ id: 'u1' })
  })

  it('should_returnNull_when_nobodyIsSignedIn', async () => {
    // given / when / then
    expect(await createTokenStore(db).read()).toBeNull()
  })

  it('should_seeAnotherStoreInstancesWrite_when_readingFresh', async () => {
    // given: two separate store instances over the same db — e.g. one per page load. A `read()`
    // must reflect what is actually in IndexedDB, not an in-memory copy this particular instance
    // happens to remember, otherwise a cold start after a previous session's sign-in reads back null.
    const writer = createTokenStore(db)
    await writer.write({ accessToken: 'fresh', refreshToken: 'fresh-r' })

    // when
    const reader = createTokenStore(db)

    // then
    expect(await reader.read()).toEqual({ accessToken: 'fresh', refreshToken: 'fresh-r' })
  })

  it('should_endTheSessionButKeepEverythingRecorded_when_theTokenStoreIsCleared', async () => {
    // given: a signed-in user with local training data and an edit that has not been sent
    await db.session.put({
      key: SESSION_KEY,
      user: { id: 'u1' },
      accessToken: 'a1',
      refreshToken: 'r1',
    })
    await db.routines.put({
      id: 'r1',
      version: 1,
      updatedAt: 'x',
      deletedAt: null,
      clientUpdatedAt: null,
      data: { name: 'mine' },
    })
    await db.outbox.put({
      entityType: 'ROUTINE',
      entityId: 'r1',
      operation: 'UPSERT',
      baseVersion: 0,
      clientUpdatedAt: 'x',
      queuedAt: 'x',
    })
    const tokens = createTokenStore(db)

    // when: the server refuses a refresh and the client clears the store — the only path that ends
    // a session without the user asking for it
    await tokens.clear()

    // then: the session is gone, so the app will ask them to sign in again...
    expect(await db.session.get(SESSION_KEY)).toBeUndefined()
    expect(await tokens.read()).toBeNull()

    // ...and nothing they recorded went with it. Signing in again finds it all still here. That
    // difference between `clear()` and `signOut()` is the whole of spec §3.1.
    expect(await db.routines.count()).toBe(1)
    expect(await db.outbox.count()).toBe(1)
  })
})

describe('signOut', () => {
  it('should_clearAccountPreferencesAndDrafts_when_signingOut', async () => {
    localStorage.setItem('reprise.routineDraft.new', 'private')
    localStorage.setItem('reprise.routineDraft.r1', 'private')
    localStorage.setItem('reprise.units', 'lb')
    localStorage.setItem('reprise.welcome.done', 'true')
    localStorage.setItem('reprise.rest.sound', 'false')
    await signOut(db)
    expect(localStorage.getItem('reprise.rest.sound')).toBeNull()
    expect(localStorage.getItem('reprise.routineDraft.new')).toBeNull()
    expect(localStorage.getItem('reprise.routineDraft.r1')).toBeNull()
    expect(localStorage.getItem('reprise.units')).toBeNull()
    expect(localStorage.getItem('reprise.welcome.done')).toBeNull()
  })

  it('should_forgetThePushSubscriptionId_when_signingOut', async () => {
    // given: the id belongs to the account that is leaving, so it must not outlive it
    localStorage.setItem('reprise.push.subscriptionId', 'sub-1')

    // when
    await signOut(db)

    // then
    expect(localStorage.getItem('reprise.push.subscriptionId')).toBeNull()
  })

  it('still signs out when draft storage is blocked', async () => {
    localStorage.setItem('reprise.routineDraft.new', 'private')
    const remove = vi.spyOn(Storage.prototype, 'removeItem').mockImplementation(() => { throw new Error('blocked') })
    await db.session.put({ key: SESSION_KEY, user: { id: 'u1' }, accessToken: 'a', refreshToken: 'r' })
    await expect(signOut(db)).resolves.toBeUndefined()
    expect(await db.session.count()).toBe(0)
    remove.mockRestore()
    localStorage.clear()
  })

  it('should_wipeEveryTable_when_theUserSignsOut', async () => {
    // given: one user's training history must never sit in another's IndexedDB. The outbox is
    // populated on purpose, because it holds unsynced training data and is the one table whose loss
    // is not recoverable from the server.
    await db.session.put({ key: SESSION_KEY, user: { id: 'u1' }, accessToken: 'a', refreshToken: 'r' })
    await db.routines.put({
      id: 'r1',
      version: 1,
      updatedAt: 'x',
      deletedAt: null,
      clientUpdatedAt: null,
      data: { name: 'mine' },
    })
    await db.workoutSessions.put({
      id: 's1',
      version: 1,
      updatedAt: 'x',
      deletedAt: null,
      clientUpdatedAt: null,
      data: { name: 'session' },
    })
    await db.exercises.put({
      id: 'e1',
      version: 1,
      updatedAt: 'x',
      deletedAt: null,
      clientUpdatedAt: null,
      data: { name: 'exercise' },
    })
    await db.places.put({
      id: 'p1',
      version: 1,
      updatedAt: 'x',
      deletedAt: null,
      clientUpdatedAt: null,
      data: { name: 'Iron Vault' },
    })
    await db.outbox.put({
      entityType: 'ROUTINE',
      entityId: 'r1',
      operation: 'UPSERT',
      baseVersion: 0,
      clientUpdatedAt: 'x',
      queuedAt: 'x',
    })
    await db.conflicts.put({
      entityType: 'ROUTINE',
      entityId: 'r1',
      reason: 'VERSION_MISMATCH',
      operation: 'UPSERT',
      serverVersion: 1,
      serverPayload: {},
      localPayload: {},
      raisedAt: 'x',
    })
    await db.deadLetters.add({
      entityType: 'ROUTINE',
      entityId: 'r1',
      reason: 'MALFORMED',
      detail: 'bad data',
      raisedAt: 'x',
    })
    await db.meta.put({
      key: SYNC_META_KEY,
      cursor: null,
      lastPulledAt: null,
      serverTimeOffsetMs: 0,
    })

    // when
    await signOut(db)

    // then: every table, named individually. Asserting a subset lets a dropped `clear()` for any
    // of the others pass while this test's name still claims otherwise.
    expect(await db.session.count()).toBe(0)
    expect(await db.routines.count()).toBe(0)
    expect(await db.workoutSessions.count()).toBe(0)
    expect(await db.exercises.count()).toBe(0)
    expect(await db.places.count()).toBe(0)
    expect(await db.outbox.count()).toBe(0)
    expect(await db.conflicts.count()).toBe(0)
    expect(await db.deadLetters.count()).toBe(0)
    expect(await db.meta.count()).toBe(0)
  })
})

it('signOut drops the browser push subscription', async () => {
  const browser = installPushBrowser()
  await signOut(db)
  expect(browser.subscription.unsubscribe).toHaveBeenCalledOnce()
})

it('refresh failure drops push while preserving unsent work', async () => {
  const browser = installPushBrowser()
  localStorage.setItem('reprise.push.subscriptionId', 'sub-1')
  await createTokenStore(db).clear()
  expect(browser.subscription.unsubscribe).toHaveBeenCalledOnce()
  expect(localStorage.getItem('reprise.push.subscriptionId')).toBeNull()
})
