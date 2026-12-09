import { inFlightSync } from '../../db/sync'

/**
 * How long to wait before asking the browser to look for a new worker again.
 *
 * The stall that triggers the ask persists across every 60-second poll until a newer bundle takes
 * over, so an unthrottled nudge would request `sw.js` once a minute for the life of the tab. Ten
 * minutes is short enough that a deploy is picked up promptly and long enough that a device which
 * is simply offline — the case where `update()` fails and the stall never clears — is not
 * retrying on every poll.
 */
const ASK_INTERVAL_MS = 10 * 60_000

let lastAskedAt: number | null = null

/** Test seam. The throttle is module state, and each test needs a fresh window. */
export function resetBundleUpdateThrottle(): void {
  lastAskedAt = null
}

/**
 * Ask the browser to check for a newer service worker.
 *
 * The stall `StaleBundleError` raises is safe — the cursor holds, so nothing the server sent is
 * lost — but it lasts until a newer bundle takes over, and that is the part the app can shorten
 * itself. The browser checks for a worker update on navigation, and a single-page app performs
 * none: a tab left open in the gym can run a superseded bundle for as long as it stays open, with
 * sync stalled the whole time. This is that missing navigation.
 *
 * Finding a worker is only half of it. `sw.ts` calls `skipWaiting` on install and `clients.claim()`
 * on activate, which makes the new worker control *fetches* — but the open document keeps running
 * the module graph it already parsed, so the stale code is still the code deciding it is stale.
 * {@link reloadOnWorkerTakeover} is the other half, and neither works without the other.
 *
 * Never rejects: it is called from the sync loop's last-resort failure handler, and `update()`
 * reaches the network — which is failing already whenever the caller is offline. A rejection here
 * would replace a diagnosable sync error with an unhandled one.
 *
 * @returns whether a registration was found and asked; `false` means there was nothing to nudge,
 *   the throttle window is still open, or the check itself failed.
 */
export async function requestBundleUpdate(): Promise<boolean> {
  try {
    const now = Date.now()
    if (lastAskedAt !== null && now - lastAskedAt < ASK_INTERVAL_MS) return false
    if (!('serviceWorker' in navigator) || navigator.serviceWorker === undefined) return false
    const registration = await navigator.serviceWorker.getRegistration()
    if (!registration) return false
    lastAskedAt = now
    await registration.update()
    return true
  } catch {
    // An update check that cannot run is not a second failure to report: the sync error that
    // triggered it is already recorded, and it is the one that describes the user's situation.
    return false
  }
}

/**
 * Reload once when a newer worker takes control of this page.
 *
 * `vite.config.ts` sets `registerType: 'autoUpdate'`, but that setting only does anything when the
 * app imports `virtual:pwa-register`, and nothing does. The generated `registerSW.js` is a bare
 * `navigator.serviceWorker.register(...)` with no `controllerchange` handling, so the configured
 * intent — update without asking — was never actually implemented. This supplies it.
 *
 * Three guards, all load-bearing:
 *
 *  - **The first change from an uncontrolled page is adopted, not acted on.** A first visit — and
 *    equally a hard reload, or a registration still installing when this runs — starts with no
 *    controller, and the first `controllerchange` is that document being claimed rather than a
 *    newer bundle replacing an older one. Tracking the controller across the event, rather than
 *    refusing to listen when there is none, means those tabs still self-heal on the *next* change
 *    instead of never arming at all.
 *  - **Reload once.** A handler that stays armed turns a worker swap into a reload loop, and this
 *    is the screen someone is holding between sets.
 *  - **Never unload mid-push.** `push` sends `POST /sync/push` and only afterwards commits the
 *    transaction that clears the sent rows; unloading in that gap resends them with a stale
 *    `baseVersion` and hands the user a conflict over their own already-applied edit. Waiting for
 *    the in-flight run costs a moment and removes a class of self-inflicted conflict that nothing
 *    in this app could previously cause on its own.
 *
 * @param reload injected so the behaviour is testable without navigating the test runner.
 */
export function reloadOnWorkerTakeover(reload: () => void = () => window.location.reload()): void {
  if (!('serviceWorker' in navigator) || navigator.serviceWorker === undefined) return

  let controller = navigator.serviceWorker.controller
  let reloading = false

  navigator.serviceWorker.addEventListener('controllerchange', () => {
    if (controller === null) {
      controller = navigator.serviceWorker.controller
      return
    }
    if (reloading) return
    reloading = true

    // `then(reload, reload)` rather than `finally`: a stalled run rejects with `StaleBundleError`,
    // and that rejection is already recorded by the loop's own handler — re-raising it here would
    // surface as an unhandled rejection on the way out of the document.
    const running = inFlightSync()
    if (running) void running.then(reload, reload)
    else reload()
  })
}
