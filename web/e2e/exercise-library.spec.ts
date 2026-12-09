import { expect, test } from '@playwright/test'
import { finishStartingSession, signIn } from './helpers'

/**
 * The exercise library reads the Dexie mirror, never the network — so every assertion past the
 * initial sign-in runs with the connection cut. That is the whole claim of the feature; proving it
 * online would prove nothing.
 */

// The seeded catalogue is pulled into IndexedDB a page at a time after sign-in (CLAUDE.md), and
// right after a fresh login is exactly when it may not have landed yet. `useSyncLoop` polls on a
// 60s interval, so a wait for the mirror to fill needs one full poll plus headroom, and 75s sits
// well inside the 120s `timeout` in `playwright.config.ts`.
//
// Deliberately longer than the sibling journeys' 15s wait for the same catalogue
// (`offline-session.spec.ts:46`). That 15s is a bet that the mirror already filled during the steps
// before it; here the catalogue read is the first thing after sign-in, with no such steps to hide
// the latency, and one missed poll would fail the run rather than slow it. The cost of the larger
// budget is nothing when the mirror is ready, which is the ordinary case.
const CATALOGUE_MIRROR_TIMEOUT_MS = 75_000

/** C4 (see `offline-routine.spec.ts`): the service worker calls `skipWaiting()` / `clients.claim()`,
 *  but control still arrives asynchronously. Nothing offline — a reload of the precached shell, or a
 *  navigation answered by `sw.ts`'s `NavigationRoute` — can be relied on until it has. */
async function waitForServiceWorkerControl(page: import('@playwright/test').Page): Promise<void> {
  await page.waitForFunction(() => navigator.serviceWorker.controller !== null)
}

test('should_browseAndFilterTheCatalogue_when_thereIsNoNetwork', async ({ browser }) => {
  test.setTimeout(120_000)

  // given: a signed-in app with the catalogue mirrored, reached through the nav bar rather than a
  // URL — clicking a link is client-side routing and touches the network not at all
  const context = await browser.newContext()
  const page = await context.newPage()
  await signIn(page)
  await waitForServiceWorkerControl(page)

  await page.getByRole('link', { name: 'Exercises' }).click()
  await expect(page.getByRole('heading', { name: 'Exercises' })).toBeVisible()
  // The seeded catalogue has to have landed before the network goes away, or the filter below has
  // nothing to filter.
  await expect(page.getByRole('link', { name: /squat/i }).first()).toBeVisible({
    timeout: CATALOGUE_MIRROR_TIMEOUT_MS,
  })

  // when: the network is cut for the whole of the rest of the journey
  await context.setOffline(true)
  await page.getByRole('searchbox', { name: 'Search exercises' }).fill('squat')
  const equipment = page.getByRole('group', { name: 'Filters' })
    .getByRole('button', { name: 'barbell', exact: true })
  await equipment.click()
  await expect(equipment).toHaveAttribute('aria-pressed', 'true')

  // then: filtering and the detail view both resolve off the mirror alone
  const firstMatch = page.getByRole('link', { name: /squat/i }).first()
  await expect(firstMatch).toBeVisible()
  await expect(firstMatch).toContainText('barbell')
  await firstMatch.click()
  await expect(page.getByRole('heading', { level: 1 })).toBeVisible()

  await context.setOffline(false)
  await context.close()
})

test('should_logAnUncataloguedExerciseByName_when_thereIsNoNetwork', async ({ browser }) => {
  test.setTimeout(120_000)

  // given: a signed-in app
  const context = await browser.newContext()
  const page = await context.newPage()
  await signIn(page)
  await waitForServiceWorkerControl(page)

  // Unique per run. `global-setup.ts` seeds one account and reuses it, so a fixed name matches more
  // session-exercise rows on every retry — the failure mode 5b's last CI fix was for.
  const name = `Zercher Carry ${crypto.randomUUID().slice(0, 8)}`

  // when: Today opens the empty-session sheet and starts it with no network
  await context.setOffline(true)
  await page.getByRole('button', { name: 'Empty session', exact: true }).click()
  await page.getByRole('dialog', { name: 'Start session', exact: true })
    .getByRole('button', { name: 'Start session', exact: true }).click()
  await finishStartingSession(page)

  // The picker lives on the session screen, not the start sheet — wait for the screen before reaching
  // for it.
  await expect(page.getByRole('button', { name: 'Complete session' })).toBeVisible()
  await page.getByRole('button', { name: 'Add exercise', exact: true }).click()
  const picker = page.getByRole('dialog', { name: 'Add exercise', exact: true })
  await picker.getByRole('searchbox', { name: 'Search exercises' }).fill(name)
  await picker.getByRole('button', { name: `Add “${name}” by name` }).click()

  // then: BR-01 accepts a customName with no exerciseId, and it renders on the Focus name button
  await expect(page.getByRole('button', { name, exact: true })).toBeVisible()

  await context.setOffline(false)
  await context.close()
})
