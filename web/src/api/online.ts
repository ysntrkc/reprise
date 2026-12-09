import { onlineManager } from '@tanstack/react-query'
import { useSyncExternalStore } from 'react'

/**
 * TanStack Query's `onlineManager` starts at `true` and changes only on `online`/`offline` events, so
 * a cold launch with no network would attempt the fetch, retry, and land in an error — instead of
 * the paused state the Stats screen reads as "needs a connection" (spec §3).
 */
onlineManager.setOnline(navigator.onLine)
// A page restored from the back-forward cache, or resumed on iOS, can come back with a different
// connection and no online/offline event; read it again.
window.addEventListener('pageshow', () => onlineManager.setOnline(navigator.onLine))

// The manager listens to the window only while something subscribes to it, and nothing does while
// App shows its loading screen: an event then would leave it reporting the connection it had before.
onlineManager.subscribe(() => {})

// Module-scope so React does not resubscribe on every render; looked up per call so a spy sees it.
const subscribe = (onStoreChange: () => void) => onlineManager.subscribe(onStoreChange)
const isOnline = () => onlineManager.isOnline()
const serverOnline = () => true

/** The device's connection, as the query cache sees it, re-rendering when it changes. */
export function useOnline(): boolean {
  return useSyncExternalStore(subscribe, isOnline, serverOnline)
}
