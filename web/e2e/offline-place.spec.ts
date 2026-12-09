import { expect, test } from '@playwright/test'
import { gotoOffline, signIn } from './helpers'

/**
 * Places are the third pushable aggregate (`SyncEntityType.PLACE`), alongside routines and
 * sessions — `features/place/writes.ts` queues through the same outbox `offline-routine.spec.ts`
 * proves for routines, unlike a custom exercise, which goes straight to REST and has no offline
 * story at all (`features/exercise/writes.ts`). A place is also the one aggregate the brief for
 * naming this scenario names explicitly: "a new gym is named while standing in it with no
 * signal." This journey is that scenario, and it is the direct analogue of
 * `offline-routine.spec.ts`, trimmed to one field because place *creation* only ever sets
 * `name` — `CreatePlaceRequest` accepts no `archived`, and `mode`/`equipment` (V17, sub-project
 * 8b) are set later, through the `PATCH` the rack editor sends, never at creation.
 */
test('should_surviveACloseAndReopenWhileOffline_when_aPlaceIsCreatedWithNoNetwork', async ({
  browser,
}) => {
  // Unique per run, same reasoning as routine-editor.spec.ts's routineName: the seeded account is
  // reused across runs and retries, so a fixed name would resolve to more `getByText` matches with
  // every retry — and would also collide with `isDuplicate`'s own warning on a re-run.
  const placeName = `Garage ${crypto.randomUUID().slice(0, 8)}`

  // given: a signed-in, installed app with the network up
  const context = await browser.newContext()
  const page = await context.newPage()
  await signIn(page)

  // C4 (see offline-routine.spec.ts): the service worker must have taken control before the
  // network is cut below, or the offline navigation to /settings/places further down has nothing
  // to serve it.
  await page.waitForFunction(() => navigator.serviceWorker.controller !== null)

  // when: the network goes away and a place is created anyway
  await context.setOffline(true)
  await gotoOffline(page, '/settings/places')
  await expect(page.getByRole('heading', { name: 'Places' })).toBeVisible()
  await page.getByLabel('Add a place').fill(placeName)
  await page.getByRole('button', { name: 'Add place' }).click()
  await expect(page.getByText(placeName)).toBeVisible()
  await expect(page.getByText(/1 change saved on this device/)).toBeVisible()

  // and: the tab is closed and reopened, still with no network
  await page.close()
  const reopened = await context.newPage()
  await gotoOffline(reopened, '/settings/places')

  // then: both the row and its queued mutation are still there
  await expect(reopened.getByText(placeName)).toBeVisible()
  await expect(reopened.getByText(/1 change saved on this device/)).toBeVisible()

  // when: the network comes back
  await context.setOffline(false)

  // then: the outbox drains, and a second context sees the place
  //
  // The generous timeout mirrors offline-routine.spec.ts's own for the identical reason: `reopened`
  // was created after `setOffline(true)` already applied, so it never sees an `online` transition
  // and `useSyncLoop` is left with only its 60-second visibility poll.
  await expect(reopened.getByText(/change saved on this device/)).toBeHidden({ timeout: 75_000 })

  const second = await browser.newContext()
  const verifier = await second.newPage()
  await signIn(verifier)
  await verifier.goto('/settings/places')
  await expect(verifier.getByText(placeName)).toBeVisible({ timeout: 30_000 })

  await second.close()
  await context.close()
})
