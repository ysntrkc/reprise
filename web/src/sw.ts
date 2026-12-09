/// <reference lib="webworker" />
import { createHandlerBoundToURL, precacheAndRoute } from 'workbox-precaching'
import { CacheableResponsePlugin } from 'workbox-cacheable-response'
import { ExpirationPlugin } from 'workbox-expiration'
import { NavigationRoute, registerRoute } from 'workbox-routing'
import { CacheFirst } from 'workbox-strategies'
import { isExerciseImageRequest } from './features/exercise/images'
import { NAVIGATION_DENYLIST } from './swNavigation'
import { notificationClickAction, parsePushPayload } from './swPush'

declare const self: ServiceWorkerGlobalScope

/**
 * The app shell, plus a runtime cache of exercise images (below) — and no API data.
 *
 * **No `/api/` response is cached here.** Dexie is the cache; a second one in the service worker
 * would put the same rows in two places and reintroduce the two-caches problem at a layer where it
 * is much harder to see (spec §4.5). The navigation route registered below is not an exception to
 * this: `NavigationRoute` only matches requests whose `mode` is `'navigate'` — the browser loading a
 * document — and an API call, issued as `fetch`, is never one. It answers `/routines`, never
 * `/api/v1/routines`.
 *
 * **Background Sync is deliberately absent.** Workbox offers it and iOS Safari does not implement
 * it — and iOS is the gym phone. Adopting it would give the project a sync path that silently never
 * runs on its primary device, which is worse than not having one because it would be believed.
 */
precacheAndRoute(self.__WB_MANIFEST)

// This is a single-page app: every route is served from one document, `index.html`, and the
// client-side router resolves the path after it loads. Precaching alone matches only the exact
// URLs in the manifest, so an offline navigation to `/routines` matches nothing and the tab shows
// the browser's own error page instead of the app — which means the app cannot be reopened at any
// route without a network, the one failure this offline-first project exists to prevent. This
// answers every navigation request from the precached shell so the router can take it from there.
// Paths served by other containers (`NAVIGATION_DENYLIST`) are left to the network.
registerRoute(new NavigationRoute(createHandlerBoundToURL('index.html'), { denylist: NAVIGATION_DENYLIST }))

// Exercise images (sub-project 23): cache-first, so a detail screen seen once shows its pictures
// with no network. Only same-origin GETs under /media/exercises/ — /api/** is never cached — and
// only 200s; 400 entries and 30 days cap the cache, so a picture replaced upstream refreshes.
registerRoute(
  ({ url, request }) => isExerciseImageRequest(url, self.location.origin, request.method),
  new CacheFirst({
    cacheName: 'exercise-images',
    plugins: [
      new CacheableResponsePlugin({ statuses: [200] }),
      new ExpirationPlugin({ maxEntries: 400, maxAgeSeconds: 30 * 24 * 60 * 60 }),
    ],
  }),
)

self.addEventListener('install', () => {
  void self.skipWaiting()
})

self.addEventListener('activate', (event) => {
  event.waitUntil(self.clients.claim())
})

// A push always shows a notification: iOS revokes the subscription of a site that receives a push
// and shows nothing. `parsePushPayload` falls back to the default text for a missing or broken body.
self.addEventListener('push', (event) => {
  const { title, body, url } = parsePushPayload(event.data?.text() ?? null)
  event.waitUntil(
    self.registration.showNotification(title, { body, icon: '/icons/192.png', data: { url } }),
  )
})

async function openTarget(target: string): Promise<void> {
  const windows = await self.clients.matchAll({ type: 'window', includeUncontrolled: true })
  const action = notificationClickAction(windows, target, self.location.origin)
  if (action.type === 'focus') await action.client.focus()
  else await self.clients.openWindow(action.url)
}

self.addEventListener('notificationclick', (event) => {
  event.notification.close()
  const data = event.notification.data as { url?: unknown } | null
  const url = typeof data?.url === 'string' ? data.url : ''
  event.waitUntil(openTarget(url))
})
