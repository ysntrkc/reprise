import { clearAccountPreferences } from '../theme/preferences'
import type { StoredTokens, TokenStore } from '../api/client'
import { unsubscribeBrowserPush } from '../features/reminder/subscribe'
import { SESSION_KEY, type RepriseDb } from './schema'

/**
 * The Dexie-backed implementation of the client's `TokenStore` port.
 *
 * The refresh token is at rest in IndexedDB, which is a deliberate trade (spec §3.1): the app is
 * served same-origin behind Caddy with no third-party scripts, and the alternative — tokens in
 * memory only — forces a re-login on every cold start, including in a gym with no network, where
 * re-login is impossible.
 */
export function createTokenStore(db: RepriseDb): TokenStore {
  return {
    async read(): Promise<StoredTokens | null> {
      const record = await db.session.get(SESSION_KEY)
      return record ? { accessToken: record.accessToken, refreshToken: record.refreshToken } : null
    },

    async write(tokens: StoredTokens): Promise<void> {
      const record = await db.session.get(SESSION_KEY)
      // A rotation replaces the tokens and nothing else — the user record is who they are.
      await db.session.put({
        key: SESSION_KEY,
        user: record?.user ?? {},
        accessToken: tokens.accessToken,
        refreshToken: tokens.refreshToken,
      })
    },

    async clear(): Promise<void> {
      await db.session.delete(SESSION_KEY)
      await unsubscribeBrowserPush()
    },
  }
}

/**
 * Signing out wipes every local table: another user's training history must never sit in this
 * database, and these are shared devices as often as personal ones.
 *
 * The tables are taken from `db.tables` rather than listed here, and that is the fix for a leak
 * this file predicted and then suffered. `features/auth/api.ts` already argued that the wipe
 * belongs in one place because "a table added to the schema and forgotten here would be exactly
 * the leak this exists to prevent" — and the very next table added to the schema, `places`, was
 * forgotten here, in both the transaction scope and the `clear()` list. A hand-maintained list of
 * every table cannot be kept correct by a comment warning that it must be; asking Dexie which
 * tables exist cannot go stale.
 *
 * A table that must *survive* a sign-out would now need an explicit exception here. There is none
 * today, and that is the safer direction to fail in: wiping one table too many costs a re-sync,
 * while missing one leaks the previous user's data to the next.
 *
 * That includes the outbox, so any write that has not reached the server is destroyed here. It is
 * the deliberate trade — leaving one user's unsent sets behind for the next person to sync under
 * their own account would be worse — but it is a real cost, and the caller is the right place to
 * warn about it: a sign-out with a non-empty outbox should tell the user what they are about to
 * lose before it happens.
 */
export async function signOut(db: RepriseDb): Promise<void> {
  await db.transaction('rw', db.tables, async () => {
    await Promise.all(db.tables.map((table) => table.clear()))
  })
  clearAccountPreferences()
  // Also here, not only in `unsubscribeThisDevice`: that one is best effort, and the next account on
  // this device must never inherit the previous one's "Notify this phone".
  await unsubscribeBrowserPush()
  // Device drafts contain private training data too.
  try {
    for (const key of Object.keys(localStorage)) {
      if (key.startsWith('reprise.routineDraft.')) localStorage.removeItem(key)
    }
  } catch { /* Blocked storage must not prevent signing out. */ }
}
