import { expect, type Locator, type Page, type Route } from '@playwright/test'
import { API_BASE_URL, EMAIL, PASSWORD } from './credentials'

/** Wait for the committed first pull so an empty account cannot race Today → Welcome. */
export async function signIn(page: Page, credentials = { email: EMAIL, password: PASSWORD }): Promise<void> {
  await page.goto('/login')
  await page.getByLabel('Email').fill(credentials.email)
  // Exact: the Show toggle's accessible name ("Show password") also contains "Password".
  await page.getByLabel('Password', { exact: true }).fill(credentials.password)
  await page.getByRole('button', { name: 'Sign in' }).click()
  await expect(page).toHaveURL(/\/(routines|welcome)$/)

  let emptyAccount: boolean | null = null
  await expect.poll(async () => {
    emptyAccount = await page.evaluate(() => new Promise<boolean | null>((resolve, reject) => {
      const open = indexedDB.open('reprise')
      open.onerror = () => reject(open.error ?? new Error('Could not open the local mirror'))
      open.onsuccess = () => {
        const database = open.result
        const transaction = database.transaction(['meta', 'routines', 'workoutSessions'])
        const meta = transaction.objectStore('meta').get('sync')
        const routines = transaction.objectStore('routines').count()
        const sessions = transaction.objectStore('workoutSessions').count()
        transaction.oncomplete = () => {
          database.close()
          const sync = meta.result as { lastCompletedPullAt?: string | null } | undefined
          resolve(sync?.lastCompletedPullAt == null ? null : routines.result === 0 && sessions.result === 0)
        }
        transaction.onabort = () => { database.close(); reject(transaction.error ?? new Error('Could not read sync state')) }
      }
    }))
    return emptyAccount
  }, { timeout: 75_000 }).not.toBeNull()

  if (emptyAccount) {
    await expect(page).toHaveURL('/welcome')
    await expect(page.getByRole('heading', { name: 'Log what you lift. Nothing else.' })).toBeVisible()
    await page.getByRole('button', { name: 'Skip', exact: true }).click()
  }
  await expect(page.getByRole('heading', { name: 'Today', exact: true })).toBeVisible()
}

/** Shared-account journeys may inherit an open draft; explicitly create their own session. */
export async function finishStartingSession(page: Page): Promise<void> {
  const sessionUrl = /\/sessions\/[0-9a-f-]{36}$/
  const startAnyway = page.getByRole('dialog', { name: / is still open$/ })
    .getByRole('button', { name: 'Start anyway', exact: true })
  await expect.poll(async () => sessionUrl.test(page.url()) || await startAnyway.isVisible()).toBe(true)
  if (await startAnyway.isVisible()) await startAnyway.click()
  await expect(page).toHaveURL(sessionUrl)
}

/** Isolate journeys that change credentials or compare history, through the administrator's real invites. */
export async function seedUser(): Promise<{ email: string; password: string; accessToken: string }> {
  const email = `e2e-${crypto.randomUUID()}@example.com`
  const password = PASSWORD
  const post = (path: string, data: Record<string, string | number>, token?: string) => fetch(`${API_BASE_URL}${path}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}) },
    body: JSON.stringify(data),
  })
  const admin = await post('/auth/login', { email: EMAIL, password: PASSWORD })
  if (!admin.ok) throw new Error(`e2e administrator sign-in failed: ${admin.status}`)
  const { accessToken } = (await admin.json()) as { accessToken: string }
  const invite = await post('/invites', { email, expiresInDays: 1 }, accessToken)
  if (!invite.ok) throw new Error(`e2e invite failed: ${invite.status}`)
  const { code } = (await invite.json()) as { code: string }
  const registered = await post('/auth/register', { email, password, displayName: 'E2E Journey', inviteCode: code })
  if (!registered.ok) throw new Error(`e2e registration failed: ${registered.status}`)
  const tokens = (await registered.json()) as { accessToken: string }
  return { email, password, accessToken: tokens.accessToken }
}

/**
 * Navigate while the context is offline (it must already be).
 *
 * Playwright WebKit's offline emulation fails every navigation before the service worker answers
 * (spike 2026-10-17, spec R4), so on WebKit the navigation runs with the network up and only the
 * API cut. There this proves persistence across a closed tab with the API unreachable, not
 * network-less startup — offline-shell.spec.ts proves that. The API is cut before the network
 * returns because app start and the `online` event both trigger a sync (`useSyncLoop.ts`), and the
 * journeys assert the queued change is still waiting.
 */
export async function gotoOffline(page: Page, path: string): Promise<void> {
  if (page.context().browser()?.browserType().name() !== 'webkit') {
    await page.goto(path)
    return
  }

  const context = page.context()
  const origin = new URL(API_BASE_URL).origin
  const handler = (route: Route) => route.abort('internetdisconnected')
  await context.route(`${origin}/**`, handler)
  await context.setOffline(false)
  try {
    await page.goto(path)
  } finally {
    await context.setOffline(true)
    await context.unroute(`${origin}/**`, handler)
  }
}

/**
 * Synthetic TouchEvents with real touch lists (WebKit has no trusted swipe, spike 2026-10-17);
 * they drive FocusView's production touch handlers, not native gesture arbitration.
 */
export async function swipe(
  target: Locator,
  from: { x: number; y: number },
  to: { x: number; y: number },
): Promise<void> {
  const t0 = { identifier: 1, clientX: from.x, clientY: from.y }
  const t1 = { identifier: 1, clientX: to.x, clientY: to.y }
  await target.dispatchEvent('touchstart', {
    bubbles: true,
    cancelable: true,
    touches: [t0],
    changedTouches: [t0],
    targetTouches: [t0],
  })
  await target.dispatchEvent('touchend', {
    bubbles: true,
    cancelable: true,
    touches: [],
    changedTouches: [t1],
    targetTouches: [],
  })
}
