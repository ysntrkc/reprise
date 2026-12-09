import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import 'fake-indexeddb/auto'
import { setupServer } from 'msw/node'
import { http, HttpResponse } from 'msw'
import { createApiClient, type StoredTokens, type TokenStore } from '../../api/client'
import { OfflineError } from '../../api/offline'
import { ProblemError } from '../../api/problem'
import { db, SESSION_KEY, SYNC_META_KEY } from '../../db/schema'
import { changePassword, PASSWORD_NEEDS_CONNECTION } from './password'

const BASE = 'http://api.test/api/v1'
const credentials = { currentPassword: 'old horse battery', newPassword: 'correct horse staple' }

const server = setupServer()
beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
afterAll(() => server.close())

function inMemoryTokens(initial: StoredTokens | null): TokenStore & { current: StoredTokens | null } {
  return {
    current: initial,
    read() {
      return Promise.resolve(this.current)
    },
    write(tokens: StoredTokens) {
      this.current = tokens
      return Promise.resolve()
    },
    clear() {
      this.current = null
      return Promise.resolve()
    },
  }
}

function setOnline(value: boolean) {
  Object.defineProperty(window.navigator, 'onLine', { value, configurable: true })
}

beforeEach(async () => {
  setOnline(true)
  await db.session.clear()
  await db.meta.clear()
  await db.outbox.clear()
  await db.session.put({
    key: SESSION_KEY,
    user: { id: 'u1', email: 'sam@example.com' },
    accessToken: 'old-a',
    refreshToken: 'old-r',
  })
  await db.meta.put({ key: SYNC_META_KEY, lastUserId: 'u1', cursor: null, lastPulledAt: null, serverTimeOffsetMs: 0 })
  await db.outbox.put({
    entityType: 'ROUTINE',
    entityId: 'r1',
    operation: 'UPSERT',
    baseVersion: null,
    clientUpdatedAt: '2026-10-16T00:00:00Z',
    queuedAt: '2026-10-16T00:00:00Z',
    payload: { name: 'Unsent' },
  })
})

afterEach(() => {
  server.resetHandlers()
  setOnline(true)
  vi.restoreAllMocks()
})

describe('changePassword', () => {
  it('should_signInAgainWithTheNewPasswordAndKeepLocalData_when_theChangeSucceeds', async () => {
    // given: the server ends every session on a change, so the old tokens are dead afterwards
    let put: unknown
    let login: unknown
    server.use(
      http.put(`${BASE}/users/me/password`, async ({ request }) => {
        put = await request.json()
        return new HttpResponse(null, { status: 204 })
      }),
      http.post(`${BASE}/auth/login`, async ({ request }) => {
        login = await request.json()
        return HttpResponse.json({
          accessToken: 'new-a',
          refreshToken: 'new-r',
          expiresIn: 900,
          user: { id: 'u1', email: 'sam@example.com' },
        })
      }),
    )
    const tokens = inMemoryTokens({ accessToken: 'old-a', refreshToken: 'old-r' })

    // when
    await changePassword(createApiClient({ baseUrl: BASE, tokens }), credentials)

    // then
    expect(put).toEqual(credentials)
    expect(login).toEqual({ email: 'sam@example.com', password: credentials.newPassword })
    expect((await db.session.get(SESSION_KEY))?.accessToken).toBe('new-a')
    expect(await db.outbox.count()).toBe(1)
  })

  it('should_neitherRefreshNorSignOut_when_theCurrentPasswordIsWrong', async () => {
    // given: a 401 here would be refreshed, retried and cleared; the 403 must pass straight through
    let refreshed = false
    server.use(
      http.put(`${BASE}/users/me/password`, () =>
        HttpResponse.json(
          { status: 403, title: 'Forbidden', detail: 'Current password is incorrect', code: 'CURRENT_PASSWORD_INCORRECT', errors: [] },
          { status: 403 },
        ),
      ),
      http.post(`${BASE}/auth/refresh`, () => {
        refreshed = true
        return new HttpResponse(null, { status: 401 })
      }),
    )
    const tokens = inMemoryTokens({ accessToken: 'old-a', refreshToken: 'old-r' })

    // when
    const attempt = changePassword(createApiClient({ baseUrl: BASE, tokens }), credentials)

    // then
    await expect(attempt).rejects.toSatisfy((caught: unknown) => caught instanceof ProblemError && caught.problem.status === 403)
    expect(refreshed).toBe(false)
    expect(tokens.current).toEqual({ accessToken: 'old-a', refreshToken: 'old-r' })
    expect((await db.session.get(SESSION_KEY))?.accessToken).toBe('old-a')
  })

  it('should_stillResolve_when_theChangeSucceedsButSigningInAgainFails', async () => {
    // given: the password is already changed, so reporting a failure would invite a retry with the
    // old one; the next request signs the user out and asks for the new password
    server.use(
      http.put(`${BASE}/users/me/password`, () => new HttpResponse(null, { status: 204 })),
      http.post(`${BASE}/auth/login`, () => HttpResponse.error()),
    )
    const tokens = inMemoryTokens({ accessToken: 'old-a', refreshToken: 'old-r' })

    // when / then
    await expect(changePassword(createApiClient({ baseUrl: BASE, tokens }), credentials)).resolves.toBeUndefined()
  })

  it('should_refuseWithoutSending_when_theDeviceIsOffline', async () => {
    // given
    setOnline(false)
    const request = vi.fn()

    // when / then
    await expect(changePassword({ request } as never, credentials)).rejects.toThrow(OfflineError)
    await expect(changePassword({ request } as never, credentials)).rejects.toThrow(PASSWORD_NEEDS_CONNECTION)
    expect(request).not.toHaveBeenCalled()
  })
})
