import { beforeEach, describe, expect, it, vi, type Mock } from 'vitest'
import { RepriseDb, SESSION_KEY, SYNC_META_KEY } from '../../db/schema'
import { createTokenStore } from '../../db/tokens'
import { ProblemError, parseProblem } from '../../api/problem'
import type { ApiClient } from '../../api/client'
import { endLocalSession, forgotPassword, identityOf, register, resetPassword, signIn } from './api'

let db: RepriseDb

beforeEach(async () => {
  db = new RepriseDb(`test-${crypto.randomUUID()}`)
  await db.open()
})

const PAIR = {
  accessToken: 'a1',
  refreshToken: 'r1',
  expiresIn: 900,
  user: { id: 'u1', email: 'lifter@example.com' },
}

type AuthApiDouble = ApiClient & {
  request: ApiClient['request'] & Mock
  publicRequest: ApiClient['publicRequest'] & Mock
}

function acceptingApi(): AuthApiDouble {
  return {
    request: vi.fn(() => Promise.resolve(PAIR)) as AuthApiDouble['request'],
    publicRequest: vi.fn(() => Promise.resolve(PAIR)) as AuthApiDouble['publicRequest'],
    download: vi.fn(() => Promise.reject(new Error('unused test download'))),
  }
}

function refusingApi(status: number, title: string): AuthApiDouble {
  const problem = parseProblem(status, { title, status })
  return {
    request: vi.fn(() => Promise.reject(new ProblemError(problem))) as AuthApiDouble['request'],
    publicRequest: vi.fn(() =>
      Promise.reject(new ProblemError(problem)),
    ) as AuthApiDouble['publicRequest'],
    download: vi.fn(() => Promise.reject(new Error('unused test download'))),
  }
}

describe('signIn', () => {
  it('should_postThroughPublicRequest_when_signingIn', async () => {
    // given
    const api = acceptingApi()

    // when
    await signIn(db, api, { email: 'lifter@example.com', password: 'correct-horse' })

    // then
    expect(api.publicRequest.mock.calls).toContainEqual(['/auth/login', {
      method: 'POST',
      body: JSON.stringify({ email: 'lifter@example.com', password: 'correct-horse' }),
    }])
    expect(api.request.mock.calls).toHaveLength(0)
  })

  it('should_storeBothTheTokensAndTheUser_when_theCredentialsAreAccepted', async () => {
    // given
    const api = acceptingApi()

    // when
    await signIn(db, api, { email: 'lifter@example.com', password: 'correct-horse' })

    // then: both halves land — the tokens the sync loop needs, and the user the UI reads. They
    // live in one row but they are not the same thing: the tokens expire, the session does not.
    const record = await db.session.get(SESSION_KEY)
    expect(record?.accessToken).toBe('a1')
    expect(record?.refreshToken).toBe('r1')
    expect(record?.user).toEqual({ id: 'u1', email: 'lifter@example.com' })
  })

  it('should_leaveNoSessionBehind_when_theCredentialsAreRefused', async () => {
    // given: a 401. Writing a session here would leave the app believing someone is signed in with
    // tokens that were never issued, and the sync loop would push real data under it.
    const api = refusingApi(401, 'Unauthenticated')

    // when / then
    await expect(
      signIn(db, api, { email: 'lifter@example.com', password: 'wrong' }),
    ).rejects.toBeInstanceOf(ProblemError)
    expect(await db.session.get(SESSION_KEY)).toBeUndefined()
  })
})

describe('signing in on a device that already holds data', () => {
  async function seedLocalWork(userId: unknown): Promise<void> {
    await db.session.put({
      key: SESSION_KEY,
      user: userId === undefined ? {} : { id: userId },
      accessToken: 'old-a',
      refreshToken: 'old-r',
    })
    await db.outbox.put({
      entityType: 'ROUTINE',
      entityId: 'r1',
      operation: 'UPSERT',
      baseVersion: null,
      clientUpdatedAt: '2026-08-26T10:00:00Z',
      queuedAt: '2026-08-26T10:00:00Z',
      payload: { name: 'unsent' },
    })
    await db.routines.put({
      id: 'r1',
      version: 0,
      updatedAt: '2026-08-26T10:00:00Z',
      deletedAt: null,
      clientUpdatedAt: '2026-08-26T10:00:00Z',
      data: { name: 'unsent' },
    })
  }

  it('should_keepTheQueuedWork_when_theSameUserSignsInAgain', async () => {
    // given: a re-login after an expired refresh. The outbox may hold sets recorded in a gym and
    // never sent, and they belong to the person signing back in.
    await seedLocalWork('u1')

    // when
    await signIn(db, acceptingApi(), { email: 'lifter@example.com', password: 'correct-horse' })

    // then
    expect(await db.outbox.count()).toBe(1)
    expect(await db.routines.count()).toBe(1)
  })

  it('should_wipeEveryLocalTable_when_aDifferentUserSignsIn', async () => {
    // given: someone else's device, or a shared one. Their routines must not be visible to the
    // next person, and their queued mutations must never be pushed under the new token.
    await seedLocalWork('someone-else')

    // when
    await signIn(db, acceptingApi(), { email: 'lifter@example.com', password: 'correct-horse' })

    // then
    expect(await db.outbox.count()).toBe(0)
    expect(await db.routines.count()).toBe(0)
    expect((await db.session.get(SESSION_KEY))?.accessToken).toBe('a1')
  })

  it('should_wipeEveryLocalTable_when_theStoredSessionNamesNoUser', async () => {
    // given: the 401-on-refresh path clears the session row and leaves the mirror behind, so the
    // common case is a device whose data has no name on it at all. Wipe unless the same person
    // can be proved: a wrong wipe costs a re-sync of data the server still holds, and a wrong
    // keep shows one person's training history to another.
    await seedLocalWork(undefined)

    // when
    await signIn(db, acceptingApi(), { email: 'lifter@example.com', password: 'correct-horse' })

    // then
    expect(await db.outbox.count()).toBe(0)
    expect(await db.routines.count()).toBe(0)
  })

  it('should_wipeEveryLocalTable_when_theStoredIdIsNotAString', async () => {
    // given: `user` is a Record<string, unknown> off the wire, so `id` can be anything at all —
    // and a number that happens to equal nothing is not proof of the same person.
    await seedLocalWork(7)

    // when
    await signIn(db, acceptingApi(), { email: 'lifter@example.com', password: 'correct-horse' })

    // then
    expect(await db.outbox.count()).toBe(0)
  })

  it('should_wipeEveryLocalTable_when_theIncomingUserCarriesNoId', async () => {
    // given: the same rule from the other side — an unidentifiable arrival is not a match either
    await seedLocalWork('u1')
    const api: ApiClient = {
      request: vi.fn(() =>
        Promise.resolve({ ...PAIR, user: { email: 'lifter@example.com' } }),
      ) as ApiClient['request'],
      publicRequest: vi.fn(() =>
        Promise.resolve({ ...PAIR, user: { email: 'lifter@example.com' } }),
      ) as ApiClient['publicRequest'],
      download: vi.fn(() => Promise.reject(new Error('unused test download'))),
    }

    // when
    await signIn(db, api, { email: 'lifter@example.com', password: 'correct-horse' })

    // then
    expect(await db.outbox.count()).toBe(0)
  })

  it('should_wipeEveryLocalTable_when_aDifferentUserRegisters', async () => {
    // given: registration lands on the same device just as often as a sign-in does
    await seedLocalWork('someone-else')

    // when
    await register(db, acceptingApi(), {
      email: 'lifter@example.com',
      password: 'correct-horse',
      displayName: 'Lifter',
      inviteCode: 'INVITE-1',
    })

    // then
    expect(await db.outbox.count()).toBe(0)
  })
})

describe('signing in again after the server rejected the refresh token', () => {
  async function queueUnsentWork(): Promise<void> {
    await db.outbox.put({
      entityType: 'ROUTINE',
      entityId: 'r1',
      operation: 'UPSERT',
      baseVersion: null,
      clientUpdatedAt: '2026-08-26T10:00:00Z',
      queuedAt: '2026-08-26T10:00:00Z',
      payload: { name: 'unsent' },
    })
  }

  it('should_keepTheQueuedWork_when_theSameUserSignsInAfterTheSessionRowWasCleared', async () => {
    // given: signed in, then work recorded and not yet sent, then a refresh the server rejects —
    // which is the only path in this app that ends a session, and it deletes the session row whole
    await signIn(db, acceptingApi(), { email: 'lifter@example.com', password: 'correct-horse' })
    await queueUnsentWork()
    await createTokenStore(db).clear()

    // when: the same person signs back in
    await signIn(db, acceptingApi(), { email: 'lifter@example.com', password: 'correct-horse' })

    // then: the wipe exists to protect one user from another, and firing it here destroys the
    // sets its own owner is depending on
    expect(await db.outbox.count()).toBe(1)
  })

  it('should_wipeEveryLocalTable_when_aDifferentUserSignsInAfterTheSessionRowWasCleared', async () => {
    // given: the asymmetry is unchanged — remembering the last user makes the same-user case
    // provable, it does not make a different user's case weaker
    await signIn(db, acceptingApi(), { email: 'lifter@example.com', password: 'correct-horse' })
    await queueUnsentWork()
    await createTokenStore(db).clear()

    const other: ApiClient = {
      request: vi.fn(() =>
        Promise.resolve({ ...PAIR, user: { id: 'u2', email: 'other@example.com' } }),
      ) as ApiClient['request'],
      publicRequest: vi.fn(() =>
        Promise.resolve({ ...PAIR, user: { id: 'u2', email: 'other@example.com' } }),
      ) as ApiClient['publicRequest'],
      download: vi.fn(() => Promise.reject(new Error('unused test download'))),
    }

    // when
    await signIn(db, other, { email: 'other@example.com', password: 'correct-horse' })

    // then
    expect(await db.outbox.count()).toBe(0)
  })

  it('should_rememberTheUserOutsideTheSessionRow_when_aSessionIsStored', async () => {
    // given / when: a first-ever sign-in on a fresh device. Nothing is there to wipe, and the
    // identity has to be recorded somewhere `TokenStore.clear()` does not reach.
    await signIn(db, acceptingApi(), { email: 'lifter@example.com', password: 'correct-horse' })
    await createTokenStore(db).clear()

    // then: `signOut` wipes `meta`, so this is still gone the moment it should be
    expect((await db.meta.get(SYNC_META_KEY))?.lastUserId).toBe('u1')
    expect(await db.session.get(SESSION_KEY)).toBeUndefined()
  })

  it('should_keepTheRestOfTheSyncMeta_when_theUserIsRemembered', async () => {
    // given: the cursor and the device id live in the same record, and a whole-record put that
    // re-lists only the fields it owns has already erased `clientId` once on this branch
    await signIn(db, acceptingApi(), { email: 'lifter@example.com', password: 'correct-horse' })
    await db.meta.put({
      key: SYNC_META_KEY,
      cursor: 'cursor-1',
      lastPulledAt: '2026-08-26T10:00:00Z',
      serverTimeOffsetMs: 250,
      clientId: 'device-1',
      lastUserId: 'u1',
    })

    // when: the same user signs in again
    await signIn(db, acceptingApi(), { email: 'lifter@example.com', password: 'correct-horse' })

    // then
    const meta = await db.meta.get(SYNC_META_KEY)
    expect(meta?.clientId).toBe('device-1')
    expect(meta?.cursor).toBe('cursor-1')
    expect(meta?.lastUserId).toBe('u1')
  })
})

describe('register', () => {
  it('should_postThroughPublicRequest_when_registering', async () => {
    // given
    const api = acceptingApi()
    const form = {
      email: 'lifter@example.com',
      password: 'correct-horse',
      displayName: 'Lifter',
      inviteCode: 'INVITE-1',
    }

    // when
    await register(db, api, form)

    // then
    expect(api.publicRequest.mock.calls).toContainEqual(['/auth/register', {
      method: 'POST',
      body: JSON.stringify(form),
    }])
    expect(api.request.mock.calls).toHaveLength(0)
  })

  it('should_storeBothTheTokensAndTheUser_when_theInviteIsAccepted', async () => {
    // given
    const api = acceptingApi()

    // when
    await register(db, api, {
      email: 'lifter@example.com',
      password: 'correct-horse',
      displayName: 'Lifter',
      inviteCode: 'INVITE-1',
    })

    // then
    const record = await db.session.get(SESSION_KEY)
    expect(record?.accessToken).toBe('a1')
    expect(record?.user).toEqual({ id: 'u1', email: 'lifter@example.com' })
  })

  it('should_leaveNoSessionBehind_when_theInviteIsRejected', async () => {
    // given: a spent or unknown invite code is a 422, not a 401 — but the storage consequence is
    // identical, and that is the point being pinned.
    const api = refusingApi(422, 'Invite code is not valid')

    // when / then
    await expect(
      register(db, api, {
        email: 'lifter@example.com',
        password: 'correct-horse',
        displayName: 'Lifter',
        inviteCode: 'SPENT',
      }),
    ).rejects.toBeInstanceOf(ProblemError)
    expect(await db.session.get(SESSION_KEY)).toBeUndefined()
  })
})

describe('password recovery API calls', () => {
  it('should_postEmail_when_forgotPassword', async () => {
    // given
    const api = acceptingApi()

    // when
    await forgotPassword(api, 'lifter@example.com')

    // then
    expect(api.publicRequest.mock.calls).toContainEqual(['/auth/password/forgot', {
      method: 'POST',
      body: JSON.stringify({ email: 'lifter@example.com' }),
    }])
  })

  it('should_postTokenAndNewPassword_when_resetPassword', async () => {
    // given
    const api = acceptingApi()

    // when
    await resetPassword(api, 'reset-token', 'new-correct-horse')

    // then
    expect(api.publicRequest.mock.calls).toContainEqual(['/auth/password/reset', {
      method: 'POST',
      body: JSON.stringify({ token: 'reset-token', newPassword: 'new-correct-horse' }),
    }])
  })

  it('should_keepOutboxAndLastUserId_when_endLocalSession', async () => {
    // given
    await db.session.put({
      key: SESSION_KEY,
      user: { id: 'u1' },
      accessToken: 'a1',
      refreshToken: 'r1',
    })
    await db.outbox.put({
      entityType: 'ROUTINE',
      entityId: 'r1',
      operation: 'UPSERT',
      baseVersion: null,
      clientUpdatedAt: '2026-10-16T12:00:00Z',
      queuedAt: '2026-10-16T12:00:00Z',
      payload: { name: 'Unsent' },
    })
    await db.meta.put({
      key: SYNC_META_KEY,
      cursor: null,
      lastPulledAt: null,
      serverTimeOffsetMs: 0,
      lastUserId: 'u1',
    })

    // when
    await endLocalSession(db)

    // then
    expect(await db.session.get(SESSION_KEY)).toBeUndefined()
    expect(await db.outbox.count()).toBe(1)
    expect((await db.meta.get(SYNC_META_KEY))?.lastUserId).toBe('u1')
  })
})

describe('identityOf', () => {
  it('should_returnTheId_when_itIsANonEmptyString', () => {
    // given / when / then
    expect(identityOf({ id: 'user-1' })).toBe('user-1')
  })

  it('should_returnNull_when_thereIsNoProvableId', () => {
    // given / when / then: anything but a non-empty string is absent, never coerced into one
    expect(identityOf(undefined)).toBeNull()
    expect(identityOf({})).toBeNull()
    expect(identityOf({ id: '' })).toBeNull()
    expect(identityOf({ id: 42 })).toBeNull()
  })
})
