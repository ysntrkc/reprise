import { useEffect, useRef, useState } from 'react'
import { useLiveQuery } from 'dexie-react-hooks'
import BottomSheet from '../components/ui/BottomSheet'
import Button from '../components/ui/Button'
import { api } from '../api/instance'
import { db } from '../db/schema'
import { signOut } from '../db/tokens'
import { runSync } from '../db/sync'
import { unsubscribeThisDevice } from '../features/reminder/subscribe'

/**
 * Shown for EVERY failed sign out, not only for a thrown non-`Error`. `signOut` is a single atomic
 * Dexie `rw` transaction (`tokens.ts:46`), so a rejection guarantees a full rollback — the claim is
 * always true here. Gating it on the cause's type, as an earlier revision did, meant the likely
 * failure (a `DatabaseClosedError`) showed a raw Dexie string and no reassurance at all, on the one
 * control in this app that can destroy a user's training history.
 */
const SIGN_OUT_FAILED = 'Sign out could not complete. Nothing was deleted — try again.'
const SYNC_FAILED = 'The sync did not complete.'
/** `runSync` returns null, rather than throwing, when the 60s `useSyncLoop` poll holds the mutex. */
const SYNC_ALREADY_RUNNING = 'A sync is already running. Try again in a moment.'

/** A user-facing reason, plus the underlying cause when there was one worth showing. */
type Failure = { message: string; detail: string | null }

const detailOf = (cause: unknown): string | null => (cause instanceof Error ? cause.message : null)

/**
 * User-initiated sign out — the most destructive action in the app. `signOut` wipes every local
 * table in one transaction (its list is the single source of that list, per 5a), including the
 * outbox and dead letters, which hold work that has never reached the server.
 *
 * Three states, by what is queued and whether the device is online:
 *  - nothing pending  -> sign out immediately; a confirmation on a lossless action only teaches
 *                        the user to dismiss confirmations.
 *  - pending, online  -> "Sync now" is the primary action, "Sign out anyway" the secondary.
 *  - pending, offline -> the named-count destructive confirmation alone; offering a sync that
 *                        cannot run would be a false promise.
 *
 * No navigation on success: `App.tsx` gates the routes on a live query over `db.session`, which
 * `signOut` clears, so the router lands on /login on its own.
 */
export function SignOutControl() {
  // Both the outbox and the dead letters are unsent user work. `undefined` means the count has not
  // resolved yet and must NEVER be read as zero — the immediate path destroys the outbox
  // irreversibly. `countKnown` gates every route to that path, and the button stays disabled until
  // the count is in.
  const pending = useLiveQuery(
    async () => (await db.outbox.count()) + (await db.deadLetters.count()),
    [],
  )
  const trigger = useRef<HTMLButtonElement>(null)
  const [confirming, setConfirming] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<Failure | null>(null)

  const countKnown = pending !== undefined
  const pendingCount = pending ?? 0

  // If the pending work drains to zero while the confirmation is open — a background sync poll, or
  // the user's own "Sync now" — close the dialog rather than sign out automatically. A count
  // reaching zero on its own is not a tap, and must not stand in for one on the app's most
  // destructive control; auto-signing-out here would turn a passive background event into an
  // irreversible wipe. Back at rest, "Sign out" now takes the lossless immediate path anyway.
  useEffect(() => {
    if (confirming && pending === 0) setConfirming(false)
  }, [confirming, pending])

  // Always reset `busy` in `finally` (matching the exercise-delete control, commit e5ae9f5): a
  // rejected `signOut` must not strand the page with every button disabled forever.
  const leave = async () => {
    setError(null)
    setBusy(true)
    try {
      // First, because the server call needs the tokens `signOut` clears. It never throws and gives
      // the network a few seconds at most, so it cannot stop an offline sign-out.
      await unsubscribeThisDevice(api)
      await signOut(db)
    } catch (cause) {
      setError({ message: SIGN_OUT_FAILED, detail: detailOf(cause) })
    } finally {
      setBusy(false)
    }
  }

  const attemptSignOut = () => {
    if (!countKnown) return
    if (pendingCount === 0) {
      void leave()
      return
    }
    setConfirming(true)
  }

  // Same house pattern as `useSyncLoop`'s catch (commit d6480c6): a rejected `runSync` must not
  // escape as an unhandled rejection, and the user pressed a button — a spinner that stops with
  // nothing changed and no reason is not an acceptable answer. Surface it in the dialog so they
  // can choose between retrying and signing out anyway.
  const syncThenReview = async () => {
    setError(null)
    setBusy(true)
    try {
      // A null return is not an error: the mutex was already held. But the user pressed a button,
      // and a spinner that stops having changed nothing, for no stated reason, is the same silent
      // no-op as a swallowed rejection.
      const outcome = await runSync(db, api)
      if (outcome === null) setError({ message: SYNC_ALREADY_RUNNING, detail: null })
    } catch (cause) {
      setError({ message: SYNC_FAILED, detail: detailOf(cause) })
    } finally {
      setBusy(false)
    }
  }

  return (
    <div>
      <button
        ref={trigger}
        className="min-h-touch min-w-touch rounded-control border border-line-strong px-4 text-base font-semibold text-ink disabled:opacity-50"
        type="button"
        onClick={attemptSignOut}
        disabled={busy || !countKnown}
      >
        Sign out
      </button>

      {error !== null && !confirming && (
        <div role="alert" className="mt-2 text-sm text-warn">
          <p>{error.message}</p>
          {error.detail !== null && <p className="mt-1 text-xs">{error.detail}</p>}
        </div>
      )}

      {confirming && (
        <BottomSheet title="Sign out?" returnFocus={trigger} onClose={() => setConfirming(false)}
          action={<Button variant="ghost" aria-label="Close" onClick={() => setConfirming(false)}>×</Button>}>
          <p className="mb-3 border border-warn bg-surface p-3 text-sm text-ink">
            {`Signing out deletes everything on this device, including ${pendingCount} unsent change${
              pendingCount === 1 ? '' : 's'
            }. This cannot be undone.`}
          </p>
          {error !== null && (
            <div role="alert" className="mb-3 border border-warn p-3 text-sm text-warn">
              <p>{error.message}</p>
              {error.detail !== null && <p className="mt-1 text-xs">{error.detail}</p>}
            </div>
          )}
          {/* Online: the likely intent is to leave cleanly, one request away. Offline: a sync that
              cannot run is a false promise, so the destructive confirmation stands alone. Read
              non-reactively, as `useSyncLoop` reads it at attempt time — the dialog is short-lived. */}
          {navigator.onLine && (
            <button
              type="button"
              onClick={() => void syncThenReview()}
              disabled={busy}
              className="mb-3 min-h-14 w-full bg-accent-bg px-4 font-semibold text-accent-ink disabled:opacity-50"
            >
              Sync now
            </button>
          )}
          <button
            type="button"
            onClick={() => void leave()}
            disabled={busy}
            className="mb-3 min-h-touch w-full border border-warn px-4 text-warn disabled:opacity-50"
          >
            Sign out anyway
          </button>
          {/*
            Deliberately NOT `disabled={busy}`, unlike the two buttons above it. `busy` spans the
            whole "Sync now" push+pull round trip, so disabling this one would leave no lossless way
            out of the app's most destructive dialog while a slow network hangs. Cancel only closes
            the dialog — it cancels nothing in flight and destroys nothing, so it is safe at any
            moment. `ExerciseDetailPage.tsx:89` disables its confirm button only, for the same reason.
          */}
          <button
            type="button"
            onClick={() => setConfirming(false)}
            className="min-h-touch w-full border border-line-strong px-4"
          >
            Cancel
          </button>
        </BottomSheet>
      )}
    </div>
  )
}
