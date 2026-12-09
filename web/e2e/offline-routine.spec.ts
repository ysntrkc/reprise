import { expect, test } from '@playwright/test'
import { gotoOffline, signIn } from './helpers'

test('should_surviveACloseAndReopenWhileOffline_when_aRoutineIsCreatedWithNoNetwork', async ({ browser }) => {
  // Unique per run, as in offline-session.spec.ts: two projects and CI retries share one account,
  // so a fixed name matches every earlier run's routine too.
  const routineName = `Basement Push Day ${crypto.randomUUID().slice(0, 8)}`

  // given: a signed-in, installed app with the network up
  const context = await browser.newContext()
  const page = await context.newPage()
  await signIn(page)

  // C4: `sw.ts` calls `skipWaiting()` and `clients.claim()`, so control arrives quickly — but
  // "quickly" is still a race against this very navigation. If the worker has not activated and
  // taken control by the time the network is cut below, the reopened tab further down has nothing
  // to serve it, and the test would fail for a reason that has nothing to do with the outbox this
  // journey exists to prove. This is not a stylistic wait; without it the test is flaky in exactly
  // the way that would hide a real regression.
  await page.waitForFunction(() => navigator.serviceWorker.controller !== null)

  // when: the network goes and a routine is created anyway
  await context.setOffline(true)
  await page.getByRole('link', { name: '+ New routine', exact: true }).click()
  await page.getByLabel('Name').fill(routineName)
  await page.getByRole('button', { name: 'Save' }).click()
  await expect(page.getByText(routineName)).toBeVisible()
  await expect(page.getByText(/1 change saved on this device/)).toBeVisible()

  // and: the tab is closed and reopened, still with no network
  await page.close()
  const reopened = await context.newPage()
  await gotoOffline(reopened, '/routines')

  // then: both the row and its queued mutation are still there
  await expect(reopened.getByText(routineName)).toBeVisible()
  await expect(reopened.getByText(/1 change saved on this device/)).toBeVisible()

  // when: the network comes back
  await context.setOffline(false)

  // then: the outbox drains, and a second context sees the routine
  //
  // The timeout here is generous on purpose, not arbitrary: `reopened` was created *after*
  // `context.setOffline(true)` already applied, and on such a page Chromium's CDP-driven
  // `navigator.onLine` reports `true` from the moment of creation regardless of the context's real
  // state — it only updates on a transition, and this page never saw one, having started life
  // already offline. `setOffline(false)` therefore fires no `online` event on `reopened`, and
  // `useSyncLoop` (web/src/features/sync/useSyncLoop.ts) only has its 60-second visibility poll left
  // to fall back on. That is a CDP/Playwright artifact of a page created mid-outage, not a real
  // device's behaviour — a phone's `navigator.onLine` and its online/offline events both update
  // correctly when Wi-Fi actually returns — so the fix belongs in the timeout, not the app.
  await expect(reopened.getByText(/change saved on this device/)).toBeHidden({ timeout: 75_000 })

  const second = await browser.newContext()
  const verifier = await second.newPage()
  await signIn(verifier)
  await expect(verifier.getByText(routineName)).toBeVisible({ timeout: 30_000 })

  await second.close()
  await context.close()
})
