import { expect, test } from '@playwright/test'
import { finishStartingSession, signIn } from './helpers'

test('should_composeACardioEntryAndRestAfterTheSuperset_when_thereIsNoNetwork', async ({
  browser,
}) => {
  // Unique per run, same reasoning as offline-session.spec.ts: `global-setup.ts` seeds one account
  // and reuses it, so every run and retry leaves its routine behind on the server. A fixed name
  // would resolve to more `getByText(routineName)` matches with every retry.
  const routineName = `Superset Day ${crypto.randomUUID().slice(0, 8)}`

  // given: a signed-in, installed app with the network up
  const context = await browser.newContext()
  const page = await context.newPage()
  await signIn(page)

  // C4 (see offline-routine.spec.ts): the service worker must have taken control before the
  // network is cut below, or the offline navigations further down have nothing to serve them.
  await page.waitForFunction(() => navigator.serviceWorker.controller !== null)

  // when: the network goes away and a routine is built entirely offline
  await context.setOffline(true)
  await page.getByRole('link', { name: '+ New routine', exact: true }).click()
  await page.getByLabel('Name').fill(routineName)

  // By-name entries, not catalogue search: the catalogue is a mirrored table matched by
  // case-insensitive substring (see offline-session.spec.ts's "Barbell Squat" comment), which is
  // exactly the trap this journey has no need to walk into. The "Add ... by name" button needs
  // nothing from the mirror and appears the instant the input is non-blank, so unlike the
  // catalogue path there is no mirror-pull race to wait out here.
  const addByName = async (name: string) => {
    await page.getByRole('button', { name: '+ Add exercise', exact: true }).click()
    const picker = page.getByRole('dialog', { name: 'Add exercise', exact: true })
    await picker.getByRole('searchbox', { name: 'Search exercises' }).fill(name)
    await picker.getByRole('button', { name: `Add “${name}” by name` }).click()
  }
  await addByName('Bench')
  await addByName('Row')
  await addByName('Airdyne')

  // Open each folded row before changing its prescription; only one row opens at a time.
  const exerciseRow = (name: string) => page.getByRole('listitem').filter({ hasText: name })

  // restFor uses the just-logged member's rest. Give both members the same prescription
  // so the assertions below exercise the group boundary rather than a missing duration.
  await exerciseRow('Bench').getByRole('button', { name: 'Edit Bench', exact: true }).click()
  await exerciseRow('Bench').getByLabel('Target rest seconds').selectOption('30')
  await exerciseRow('Row').getByRole('button', { name: 'Edit Row', exact: true }).click()
  await exerciseRow('Row').getByLabel('Target rest seconds').selectOption('30')
  await exerciseRow('Airdyne').getByRole('button', { name: 'Edit Airdyne', exact: true }).click()
  await exerciseRow('Airdyne').getByRole('group', { name: 'Logged as' }).getByRole('button', { name: 'Cardio', exact: true }).click()

  // The first gap sits between Bench and Row (`SupersetLink` renders one gap per adjacent pair, in
  // list order), so the first "Superset with next exercise" button in DOM order is exactly that
  // gap — Airdyne's gap is the second and is left untouched.
  await page.getByRole('button', { name: 'Superset with next exercise' }).first().click()

  await page.getByRole('button', { name: 'Save' }).click()
  await expect(page.getByText(routineName)).toBeVisible()

  // when: Today previews and starts the routine against the Dexie mirror, still offline
  await page.getByRole('button', { name: routineName }).click()
  await page.getByRole('dialog', { name: `Start ${routineName}`, exact: true })
    .getByRole('button', { name: `Start ${routineName}`, exact: true }).click()
  await finishStartingSession(page)
  await expect(page.getByRole('button', { name: 'Log set 1' })).toBeVisible()

  // Draft sessions open Focus. Select Airdyne through List before checking its kind's fields.
  await page.getByRole('button', { name: '1 of 3' }).click()
  await page.getByRole('region', { name: 'Airdyne', exact: true }).getByRole('button').first().click()
  const focus = page.getByRole('region', { name: 'Focus exercise' })
  await expect(focus.getByLabel('Duration (s)')).toBeVisible()
  await expect(focus.getByLabel('Distance (km)')).toBeVisible()
  await expect(focus.getByLabel('RPM')).toBeVisible()
  await expect(focus.getByLabel('Reps')).toHaveCount(0)
  await expect(focus.getByRole('button', { name: /^Weight \(kg\)/ })).toHaveCount(0)
  await expect(focus.getByRole('button', { name: 'Plates' })).toHaveCount(0)

  // The footer logs the live set and advances to the next member. Rest starts only at group end.
  await page.getByRole('button', { name: '3 of 3' }).click()
  await page.getByRole('region', { name: 'Bench', exact: true }).getByRole('button').first().click()
  const skipButton = page.getByRole('button', { name: 'Skip' })
  await page.getByRole('button', { name: 'Log set 1' }).click()
  await expect(focus.getByRole('button', { name: 'Row', exact: true })).toBeVisible()
  await expect(skipButton).toBeHidden()
  await page.getByRole('button', { name: 'Log set 1' }).click()
  await expect(skipButton).toBeVisible()

  await context.close()
})
