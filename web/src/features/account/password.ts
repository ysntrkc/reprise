import type { ApiClient } from '../../api/client'
import { requireOnline } from '../../api/offline'
import { db, SESSION_KEY } from '../../db/schema'
import { signIn } from '../auth/api'

export const PASSWORD_NEEDS_CONNECTION = 'Changing your password needs a connection'

export async function changePassword(
  api: ApiClient,
  credentials: { currentPassword: string; newPassword: string },
): Promise<void> {
  requireOnline(PASSWORD_NEEDS_CONNECTION)
  // Read first: the session row is replaced by the sign-in below.
  const email = (await db.session.get(SESSION_KEY))?.user.email
  await api.request('/users/me/password', { method: 'PUT', body: JSON.stringify(credentials) })
  // The server has just ended every session, this one included. The same user signing in again
  // keeps the outbox and the mirror. A failure here is swallowed on purpose: the password did
  // change, so the user's next request signs them out and asks for the new one.
  if (typeof email === 'string') {
    await signIn(db, api, { email, password: credentials.newPassword }).catch(() => undefined)
  }
}
