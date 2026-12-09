import { expect, test, type APIRequestContext, type Page } from '@playwright/test'
import { finishStartingSession, gotoOffline, signIn } from './helpers'
import { API_BASE_URL, EMAIL, PASSWORD } from './credentials'

/**
 * Pound racks (sub-project 46, Task 14): native lb equipment must survive offline editing, a
 * controlling service worker, the outbox and a second device; stored loads stay kilograms; removal
 * is only ever explicit; and two same-kind racks across units switch suggestions off.
 *
 * Places the spec needs on the server are seeded through the API (a token from the real login
 * endpoint, as offline-session.spec.ts does) with a unique name per run, so leftovers from earlier
 * runs never match. Creation through the rack editor is journey 1's own subject.
 */

type Rack = Record<string, unknown>
type ServerPlace = { id: string; name: string; archived: boolean; version: number; equipment?: Rack[] }

const LB_COUNT_BARBELL: Rack = {
  kind: 'BARBELL', mode: 'COUNT', unit: 'lb', base: 45, implementCount: 1,
  plates: [{ size: 45, count: 4 }, { size: 25, count: 2 }],
}
const KG_DUMBBELL: Rack = { kind: 'FIXED_DUMBBELL', mode: 'RANGE', baseKg: 0, implementCount: 2, minKg: 5, maxKg: 20, stepKg: 5 }

const unique = (prefix: string) => `${prefix} ${crypto.randomUUID().slice(0, 8)}`

// One API sign-in for the whole file: the login endpoint is rate-limited (CI runs the default
// limits), and the UI journeys sign in too, so a login per helper call trips 429 mid-suite.
let token: string | undefined
async function authHeaders(request: APIRequestContext) {
  if (token === undefined) {
    const login = await request.post(`${API_BASE_URL}/auth/login`, { data: { email: EMAIL, password: PASSWORD } })
    expect(login.status(), 'e2e API sign-in').toBe(200)
    token = ((await login.json()) as { accessToken: string }).accessToken
  }
  return { Authorization: `Bearer ${token}` }
}

async function serverPlace(request: APIRequestContext, name: string): Promise<ServerPlace | undefined> {
  const response = await request.get(`${API_BASE_URL}/places?limit=200`, { headers: await authHeaders(request) })
  const places = (await response.json()) as ServerPlace[]
  return places.find((place) => place.name === name)
}

/** A place with `equipment` already on the server (marker 1: the native-aware client's protocol). */
async function seedPlace(request: APIRequestContext, name: string, equipment: Rack[]): Promise<string> {
  const headers = await authHeaders(request)
  const id = crypto.randomUUID()
  const created = await request.post(`${API_BASE_URL}/places`, { headers, data: { id, name } })
  expect(created.status()).toBe(201)
  const patched = await request.patch(`${API_BASE_URL}/places/${id}`, {
    headers: { ...headers, 'If-Match': '0' },
    data: { name, mode: 'DESCRIBED', equipment, nativeEquipmentVersion: 1 },
  })
  expect(patched.status()).toBe(200)
  return id
}

/** The service worker must control the page before the network is cut (C4, offline-routine.spec.ts). */
async function controlled(page: Page) {
  await page.waitForFunction(() => navigator.serviceWorker.controller !== null)
}

/** A routine with one barbell exercise at `placeName`, created online. Returns its name. */
async function routineAt(page: Page, placeName: string): Promise<string> {
  const routineName = unique('Rack Day')
  await page.goto('/routines')
  await page.getByRole('link', { name: '+ New routine', exact: true }).click()
  await page.getByLabel('Name').fill(routineName)
  await page.getByLabel('Place').selectOption({ label: placeName })
  await page.getByRole('button', { name: '+ Add exercise', exact: true }).click()
  const picker = page.getByRole('dialog', { name: 'Add exercise', exact: true })
  await picker.getByRole('searchbox', { name: 'Search exercises' }).fill('Barbell Squat')
  // The catalogue row, not "Add “Barbell Squat” by name": that custom-name button appears at once and
  // would make a by-name exercise with no equipment, which no rack kind is selected for.
  await picker.getByRole('button', { name: /^Barbell Squat barbell/ }).click({ timeout: 15_000 })
  await page.getByRole('button', { name: 'Save' }).click()
  await expect(page.getByText(routineName)).toBeVisible()
  return routineName
}

async function startSession(page: Page, routineName: string) {
  await page.getByRole('button', { name: routineName }).click()
  await page.getByRole('dialog', { name: `Start ${routineName}`, exact: true })
    .getByRole('button', { name: `Start ${routineName}`, exact: true }).click()
  await finishStartingSession(page)
  await expect(page).toHaveURL(/\/sessions\/[0-9a-f-]{36}$/)
}

/** The Places row of one named place, so facts are never read off another run's leftovers. */
const row = (page: Page, name: string) => page.getByRole('link', { name: `Edit equipment at ${name}` })

const OUTBOX_DRAIN = { timeout: 75_000 }

test('should_persistAndSyncANativePoundRack_when_itIsDescribedOffline', async ({ browser }) => {
  test.setTimeout(240_000)
  const placeName = unique('Pound Garage')

  // given: a signed-in installed app with a synced, undescribed place
  const context = await browser.newContext()
  const page = await context.newPage()
  await signIn(page)
  await controlled(page)
  await page.goto('/settings/places')
  await page.getByLabel('Add a place').fill(placeName)
  await page.getByRole('button', { name: 'Add place' }).click()
  await expect(page.getByText(/change saved on this device/)).toBeVisible()
  await expect(page.getByText(/change saved on this device/)).toBeHidden(OUTBOX_DRAIN)

  // when: offline, an lb barbell with counted plates is described and saved
  await context.setOffline(true)
  await page.getByRole('link', { name: `Describe equipment at ${placeName}` }).click()
  await page.getByRole('button', { name: '+ Add barbell' }).click()
  await page.getByRole('button', { name: 'lb', exact: true }).click()
  await page.getByRole('button', { name: 'Continue in lb' }).click()
  for (let i = 0; i < 4; i++) await page.getByRole('button', { name: 'Add one 45 lb plate' }).click()
  for (let i = 0; i < 2; i++) await page.getByRole('button', { name: 'Add one 25 lb plate' }).click()
  await page.getByRole('button', { name: 'Save equipment' }).click()
  await expect(row(page, placeName)).toContainText('45 lb bar · 6 plate sizes')

  // then: it survives a close and reopen under the controlling worker, still offline
  await page.close()
  const reopened = await context.newPage()
  await gotoOffline(reopened, '/settings/places')
  await expect(row(reopened, placeName)).toContainText('45 lb bar · 6 plate sizes')
  await expect(reopened.getByText(/change saved on this device/)).toBeVisible()

  // when: the network returns and the outbox drains
  await context.setOffline(false)
  await expect(reopened.getByText(/change saved on this device/)).toBeHidden(OUTBOX_DRAIN)

  // then: the server holds the native entry untouched, and a second context shows the same facts
  const stored = await serverPlace(reopened.request, placeName)
  expect(stored?.equipment).toMatchObject([{
    kind: 'BARBELL', mode: 'COUNT', unit: 'lb', base: 45, implementCount: 1,
    plates: expect.arrayContaining([{ size: 45, count: 4 }, { size: 25, count: 2 }]),
  }])
  const second = await browser.newContext()
  const verifier = await second.newPage()
  await signIn(verifier)
  await verifier.goto('/settings/places')
  await expect(row(verifier, placeName)).toContainText('45 lb bar · 6 plate sizes', { timeout: 30_000 })
  await second.close()
  await context.close()
})

test('should_storeKilogramsAndSyncThem_when_aSessionLoadsAPoundBarbell', async ({ browser }) => {
  test.setTimeout(240_000)
  const placeName = unique('Pound Gym')

  // given: a place with an lb COUNT barbell, a routine there, and a started session (kg account)
  const context = await browser.newContext()
  const page = await context.newPage()
  await seedPlace(page.request, placeName, [LB_COUNT_BARBELL])
  await signIn(page)
  await controlled(page)
  const routineName = await routineAt(page, placeName)
  await expect(page.getByText(/change saved on this device/)).toBeHidden(OUTBOX_DRAIN)
  await startSession(page, routineName)
  const sessionId = /\/sessions\/([0-9a-f-]{36})$/.exec(page.url())![1]!

  // when: the weight sheet adds a pair of 45 lb plates to the 45 lb bar
  await page.getByRole('button', { name: /^Weight \(kg\):/ }).click()
  const sheet = page.getByRole('dialog')
  await sheet.getByLabel('Weight (kg)').fill('20')
  await sheet.getByRole('button', { name: /^Add a pair of 45 lb plates/ }).click()

  // then: the account sees kilograms with the rack's own figure beside it
  await expect(sheet.getByRole('button', { name: 'Use 61.23 kg · 135 lb' })).toBeVisible()
  await sheet.getByRole('button', { name: 'Use 61.23 kg · 135 lb' }).click()
  await page.getByRole('button', { name: 'Log set 1' }).click()
  await page.getByRole('button', { name: 'Complete session' }).click()
  await expect(page.getByRole('button', { name: 'Reopen' })).toBeVisible()

  // and: it reaches the server as kilograms
  await expect(page.getByText(/change saved on this device/)).toBeHidden(OUTBOX_DRAIN)
  const detail = await page.request.get(`${API_BASE_URL}/workout-sessions/${sessionId}`, { headers: await authHeaders(page.request) })
  const body = (await detail.json()) as { exercises: { sets: { weightKg: number }[] }[] }
  expect(Number(body.exercises[0]?.sets[0]?.weightKg)).toBe(61.23)
  await context.close()
})

test('should_removeOnlyDeliberately_when_aPoundBarbellIsRemovedOfflineBesideAnotherEdit', async ({ browser }) => {
  test.setTimeout(240_000)
  const removedName = unique('Remove Gym')
  const keptName = unique('Keep Gym')

  // given: one place with an lb barbell and a kg dumbbell, another with the same pair
  const context = await browser.newContext()
  const page = await context.newPage()
  await seedPlace(page.request, removedName, [LB_COUNT_BARBELL, KG_DUMBBELL])
  await seedPlace(page.request, keptName, [LB_COUNT_BARBELL, KG_DUMBBELL])
  await signIn(page)
  await controlled(page)
  await page.goto('/settings/places')
  await expect(page.getByText(removedName)).toBeVisible({ timeout: 30_000 })
  await context.setOffline(true)

  // when: the lb barbell is removed, then the same place is edited again before reconnecting
  // (the app has no rename control, and the server list hides archived places, so a second
  // equipment edit stands in for "another write queued behind the removal")
  await page.getByRole('link', { name: `Edit equipment at ${removedName}` }).click()
  await page.getByRole('button', { name: 'Remove Barbell (lb)' }).click()
  await page.getByRole('button', { name: 'Save equipment' }).click()
  await page.getByRole('link', { name: `Edit equipment at ${removedName}` }).click()
  await page.getByLabel('Heaviest (kg)').fill('25')
  await page.getByRole('button', { name: 'Save equipment' }).click()

  // and: an edit elsewhere that does not remove anything (one more 25 lb plate)
  await page.getByRole('link', { name: `Edit equipment at ${keptName}` }).click()
  await page.getByRole('button', { name: 'Add one 25 lb plate' }).click()
  await page.getByRole('button', { name: 'Save equipment' }).click()
  await expect(page.getByText(/changes? saved on this device/)).toBeVisible()
  await context.setOffline(false)
  await expect(page.getByText(/changes? saved on this device/)).toBeHidden(OUTBOX_DRAIN)

  // then: the deliberate removal and the later edit both applied; the dumbbell stayed
  const removed = await serverPlace(page.request, removedName)
  expect(removed?.equipment).toMatchObject([{ kind: 'FIXED_DUMBBELL', maxKg: 25 }])
  expect(removed?.equipment).toHaveLength(1)

  // and: no deletion by omission - the edited place still has its native lb barbell, now 3 x 25
  const kept = await serverPlace(page.request, keptName)
  expect(kept?.equipment).toHaveLength(2)
  expect(kept?.equipment).toContainEqual(expect.objectContaining({
    kind: 'BARBELL', unit: 'lb', plates: expect.arrayContaining([{ size: 25, count: 3 }]),
  }))
  await context.close()
})

test('should_turnSuggestionsOff_when_aKgAndAnLbBarbellShareAPlace', async ({ browser }) => {
  test.setTimeout(240_000)
  const placeName = unique('Both Racks')

  // given: a place holding a legacy kg barbell and a native lb barbell
  const context = await browser.newContext()
  const page = await context.newPage()
  await seedPlace(page.request, placeName, [
    { kind: 'BARBELL', mode: 'PLENTIFUL', baseKg: 20, implementCount: 1, stepKg: 2.5 },
    { kind: 'BARBELL', mode: 'PLENTIFUL', unit: 'lb', base: 45, implementCount: 1, step: 5 },
  ])
  await signIn(page)

  // when: the rack editor opens
  await page.goto('/settings/places')
  await page.getByRole('link', { name: `Edit equipment at ${placeName}` }).click({ timeout: 30_000 })

  // then: it names the pair and offers no second barbell
  await expect(page.getByText('Two barbells here')).toBeVisible()
  await expect(page.getByRole('button', { name: '+ Add barbell' })).toHaveCount(0)

  // and: a session there says suggestions are off
  const routineName = await routineAt(page, placeName)
  await startSession(page, routineName)
  await expect(page.getByText('Two barbells at this place, so rack suggestions are off. Remove one in Places.')).toBeVisible()
  await context.close()
})
