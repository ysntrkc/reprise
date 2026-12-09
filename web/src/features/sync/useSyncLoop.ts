import { useEffect } from 'react'
import { api } from '../../api/instance'
import { db } from '../../db/schema'
import {
  StaleBundleError,
  type SyncOutcome,
  recordSyncFailure,
  runSync,
  syncFailureReason,
} from '../../db/sync'
import { requestBundleUpdate } from './bundleUpdate'

const POLL_INTERVAL_MS = 60_000

/**
 * A failed *push* was already visible — the outbox count stays non-zero on screen for as long as
 * pushes keep failing, so the consequence is on screen even when the failure is not. A failed
 * *pull* with an empty outbox was not: the user saw stale data with nothing to indicate it. That
 * gap is what this records; a later screen surfaces it, and the next successful run clears it.
 */
function recordFailure(cause: unknown): void {
  const reason = syncFailureReason(cause)

  // One failure the app can act on rather than only report. A stalled feed clears itself the
  // moment a newer bundle takes over, and the browser looks for one on navigation — which a
  // single-page app never performs, so a tab left open stays stalled until the user happens to
  // reload. Asking here means they usually do not have to. Narrowed to this error on purpose: a
  // plain network failure says nothing about the bundle's age, and checking on every failed sync
  // would put a request on the wire every 60 seconds for a device that is simply offline.
  if (cause instanceof StaleBundleError) void requestBundleUpdate()
  // This is the loop's last-resort handler, so it must not itself throw into nothing. The meta
  // write can reject if IndexedDB is gone (a `signOut` closed the db, storage quota) — log it
  // rather than raise an unhandled rejection.
  recordSyncFailure(db, reason, new Date().toISOString()).catch((writeError: unknown) => {
    console.error('Sync failed, and recording that failure to local storage also failed:', writeError)
  })
}

/**
 * Act on a run that *succeeded*, which is the case worth watching now that the feed filters.
 *
 * A pull sends `?types=` naming what this bundle can mirror, and the server withholds the rest and
 * lists it in `omittedTypes`. That is a clean, error-free sync — and precisely the danger: a tab
 * left behind by a deploy would otherwise sync happily forever while an entire entity type never
 * arrives, with nothing anywhere to say so. Before the filter existed, the same skew announced
 * itself loudly as a `StaleBundleError` stall.
 *
 * The remedy is identical to the stall's, and so is the argument for it: the browser only looks for
 * a new worker on navigation, which a single-page app never performs. `requestBundleUpdate`
 * throttles itself, so a server that stays ahead of this bundle does not turn every poll into a
 * request for `sw.js`.
 *
 * A `null` outcome means the mutex was held and nothing ran; there is nothing to read from it.
 */
function actOnOutcome(outcome: SyncOutcome | null): void {
  if (outcome !== null && outcome.omittedTypes.length > 0) void requestBundleUpdate()
}

/**
 * Foreground-only, for the reason recorded in `sw.ts`. Triggers: app start, signing in, regaining
 * the network, and a poll while the tab is visible. `runSync` is its own mutex, so overlapping
 * triggers are free — but that also means a trigger that arrives mid-run is dropped rather than
 * queued; the next poll picks the work up within `POLL_INTERVAL_MS`.
 *
 * @param signedIn Whether a session currently exists (`useSession().user !== null`). "App start"
 *   fires on the login page, before any session exists — that attempt gets a 401 and nothing more,
 *   because the effect it lives in mounts exactly once for the app's whole lifetime and does not
 *   re-run just because the user later signs in. Without `signedIn` in the dependency array, a
 *   user signing in on a fresh device saw an empty "Routines" list for up to `POLL_INTERVAL_MS`
 *   before anything arrived — this parameter is what makes sign-in itself a trigger, by tearing
 *   down and re-running the effect the moment it flips from `false` to `true`.
 *
 *   The same dependency means the effect also re-runs on `true → false` — signing out — and
 *   `attempt` checks `signedIn` itself (the one place, rather than at each of its three call
 *   sites: the immediate call, the `online` listener and the interval) precisely so that
 *   transition attempts nothing. `signOut` wipes every local table; a sync racing that wipe, with
 *   no session to authenticate it, is a shape nobody has reasoned about, and the trigger exists
 *   for a sign-in with a list to fill, not a sign-out with none.
 */
export function useSyncLoop(signedIn: boolean): void {
  useEffect(() => {
    const attempt = () => {
      if (signedIn && navigator.onLine) void runSync(db, api).then(actOnOutcome, recordFailure)
    }

    attempt()
    window.addEventListener('online', attempt)
    const timer = window.setInterval(() => {
      if (document.visibilityState === 'visible') attempt()
    }, POLL_INTERVAL_MS)

    return () => {
      window.removeEventListener('online', attempt)
      window.clearInterval(timer)
    }
  }, [signedIn])
}
