import type { ApiClient } from '../../api/client'
import { SESSION_KEY, SYNC_META_KEY, type RepriseDb } from '../../db/schema'
import { createTokenStore, signOut } from '../../db/tokens'

type TokenPairResponse = {
  accessToken: string
  refreshToken: string
  expiresIn: number
  user: Record<string, unknown>
}

/**
 * The user's id, or null when there is nothing that can serve as proof of identity.
 *
 * `user` is whatever the wire sent, typed `Record<string, unknown>`, so anything that is not a
 * non-empty string is treated as absent rather than coerced into one.
 */
export function identityOf(user: Record<string, unknown> | undefined): string | null {
  const id = user?.id
  return typeof id === 'string' && id.length > 0 ? id : null
}

/**
 * Who this device belonged to last.
 *
 * `meta` first, because it is the copy that survives `TokenStore.clear()`. The session row is the
 * fallback for a device that signed in before this field existed, and for nothing else.
 */
async function rememberedIdentity(db: RepriseDb): Promise<string | null> {
  const remembered = (await db.meta.get(SYNC_META_KEY))?.lastUserId
  if (typeof remembered === 'string' && remembered.length > 0) return remembered
  return identityOf((await db.session.get(SESSION_KEY))?.user)
}

/**
 * Record who this device now belongs to, without disturbing the rest of the record.
 *
 * The defaults are listed before the spread and the new field after it, the same shape `clientId`
 * uses: a whole-record put that re-lists only the fields it owns has already erased a sibling once
 * on this branch, and it type-checked while doing it.
 */
async function rememberUser(db: RepriseDb, userId: string): Promise<void> {
  await db.transaction('rw', db.meta, async () => {
    const existing = await db.meta.get(SYNC_META_KEY)
    await db.meta.put({
      key: SYNC_META_KEY,
      cursor: null,
      lastPulledAt: null,
      serverTimeOffsetMs: 0,
      ...existing,
      lastUserId: userId,
    })
  })
}

/**
 * Everything in this database belongs to one person, and signing in is the moment that person can
 * change.
 *
 * The rule is deliberately asymmetric: wipe unless the same user can be *proved*, not merely
 * unless a different one can be. A wrong wipe costs one user a re-sync of data the server still
 * holds. A wrong keep shows one person's training history to another and pushes their queued
 * mutations under the new account's token. Those are not comparable, so an unknown id on either
 * side counts as a different person.
 *
 * The matching case is the one exception and it earns it: a re-login as the same user is how a
 * session resumes after a rejected refresh, and the outbox may hold sets recorded in a gym and
 * never sent. Reading the stored id off the session row alone made that case unprovable in exactly
 * the situation it was written for — `TokenStore.clear()` deletes that row whole — so the wipe fired
 * on the user it was protecting. `SyncMeta.lastUserId` is the copy that survives.
 *
 * The wipe is `signOut` itself rather than a second copy of the table list: a table added to the
 * schema and forgotten here would be exactly the leak this exists to prevent.
 */
async function storeSession(db: RepriseDb, pair: TokenPairResponse): Promise<void> {
  const stored = await rememberedIdentity(db)
  const incoming = identityOf(pair.user)
  if (stored === null || incoming === null || stored !== incoming) {
    await signOut(db)
  }

  await db.session.put({
    key: SESSION_KEY,
    user: pair.user,
    accessToken: pair.accessToken,
    refreshToken: pair.refreshToken,
  })
  // After the wipe, never before: `signOut` clears `meta`, and remembering the user first would
  // hand the next sign-in a proof of identity that the wipe was supposed to have destroyed.
  if (incoming !== null) await rememberUser(db, incoming)
}

export async function signIn(
  db: RepriseDb,
  api: ApiClient,
  credentials: { email: string; password: string },
): Promise<void> {
  const pair = await api.publicRequest<TokenPairResponse>('/auth/login', {
    method: 'POST',
    body: JSON.stringify(credentials),
  })
  await storeSession(db, pair)
}

export async function register(
  db: RepriseDb,
  api: ApiClient,
  form: { email: string; password: string; displayName: string; inviteCode: string },
): Promise<void> {
  const pair = await api.publicRequest<TokenPairResponse>('/auth/register', {
    method: 'POST',
    body: JSON.stringify(form),
  })
  await storeSession(db, pair)
}

export async function forgotPassword(api: ApiClient, email: string): Promise<void> {
  await api.publicRequest('/auth/password/forgot', {
    method: 'POST',
    body: JSON.stringify({ email }),
  })
}

export async function resetPassword(
  api: ApiClient,
  token: string,
  newPassword: string,
): Promise<void> {
  await api.publicRequest('/auth/password/reset', {
    method: 'POST',
    body: JSON.stringify({ token, newPassword }),
  })
}

export async function endLocalSession(db: RepriseDb): Promise<void> {
  await createTokenStore(db).clear()
}
