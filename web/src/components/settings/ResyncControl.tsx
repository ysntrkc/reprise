import { useState } from 'react'
import { api } from '../../api/instance'
import { db } from '../../db/schema'
import { StaleBundleError, runSync } from '../../db/sync'
import { requestBundleUpdate } from '../../features/sync/bundleUpdate'
import { TOUCH_MIN_CLASS } from '../ui/touch'

/** `runSync` answers null rather than throwing while the 60-second poll holds the mutex. */
const ALREADY_RUNNING = 'A sync is already running. Try again in a moment.'

type Result =
  | { kind: 'idle' }
  | { kind: 'working' }
  | { kind: 'done'; pulled: number; withheld: boolean }
  | { kind: 'busy' }
  | { kind: 'failed'; detail: string }

/**
 * Re-read the whole change feed, ignoring the stored cursor.
 *
 * This exists because the cursor can be *ahead* of what this device actually holds, and no
 * ordinary sync can recover from that: `pull` writes the cursor at the end of every page, so a row
 * that was not mirrored when its page went by is never offered again. A bundle too old to
 * understand a type the server had already started sending is how that happened in practice —
 * `StaleBundleError` now stops the cursor before it can, but a device that stepped past rows
 * before that existed stays short until something re-reads the feed from the beginning.
 *
 * Safe to press at any time, which is why it carries no confirmation: the push runs first, and
 * `applyChange` answers `skipped-pending` for any row the outbox still holds, so nothing queued
 * can be overwritten by the re-read. The cost is one full walk of the feed, not data.
 */
export default function ResyncControl() {
  const [result, setResult] = useState<Result>({ kind: 'idle' })

  const repair = async () => {
    setResult({ kind: 'working' })
    try {
      const outcome = await runSync(db, api, { full: true })
      // A run that *succeeds* while the server withholds types is the shape this failure takes now
      // that the feed filters: no throw, no stall, just a table that stays empty. Same remedy as
      // the `StaleBundleError` branch below, and for the same reason — the person who pressed this
      // is trying to fix exactly this, so leaving the ask to the next poll is a diagnosis without a
      // remedy. `requestBundleUpdate` throttles itself, so calling it from both places is safe.
      const withheld = outcome !== null && outcome.omittedTypes.length > 0
      if (withheld) void requestBundleUpdate()
      // A `null` return is not a completed repair. Reporting it as one would tell a stuck user
      // their problem is fixed at the moment it demonstrably is not.
      setResult(
        outcome === null ? { kind: 'busy' } : { kind: 'done', pulled: outcome.pulled, withheld },
      )
    } catch (cause) {
      // The one screen that tells the user their bundle is too old should also be the one that
      // does something about it. Whoever just pressed this is actively trying to fix exactly this;
      // leaving the ask to the next 60-second poll gives them the diagnosis without the remedy.
      // Safe to call from both places: `requestBundleUpdate` throttles itself.
      if (cause instanceof StaleBundleError) void requestBundleUpdate()
      setResult({
        kind: 'failed',
        detail: cause instanceof Error ? cause.message : 'The re-read did not complete.',
      })
    }
  }

  return (
    <div className="mt-2">
      <button
        onClick={() => void repair()}
        disabled={result.kind === 'working'}
        className={`${TOUCH_MIN_CLASS} inline-flex items-center rounded-control border border-line px-3 text-sm text-ink disabled:opacity-60`}
      >
        {result.kind === 'working' ? 'Re-reading…' : 'Re-read everything from the server'}
      </button>
      <p className="mt-1 text-xs text-ink-dim">
        Use this if something you expect to see is missing. It re-reads the whole feed instead of
        continuing from the last position, and cannot overwrite changes still waiting to be sent.
      </p>
      {result.kind === 'done' && !result.withheld && (
        <p className="mt-1 text-xs text-ink">
          {result.pulled === 0
            ? 'Finished — this device was already up to date.'
            : `Finished — ${result.pulled} records were re-read from the server.`}
        </p>
      )}
      {result.kind === 'done' && result.withheld && (
        <p role="alert" className="mt-1 text-xs font-medium text-warn">
          Some of your data needs a newer version of the app to read, so re-reading cannot bring it
          back. Nothing has been lost — it is safe on the server. Checking for an update now; if one
          is found, this page will reload on its own.
        </p>
      )}
      {result.kind === 'busy' && <p className="mt-1 text-xs text-ink">{ALREADY_RUNNING}</p>}
      {result.kind === 'failed' && (
        <p role="alert" className="mt-1 text-xs font-medium text-warn">
          The re-read did not complete: {result.detail}
        </p>
      )}
    </div>
  )
}
