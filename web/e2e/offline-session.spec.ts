import { expect, test } from '@playwright/test'
import { finishStartingSession, gotoOffline, signIn } from './helpers'
import { API_BASE_URL, EMAIL, PASSWORD } from './credentials'

test('should_arriveCompletedWithItsRoutineLink_when_aSessionIsLoggedOfflineFromARoutine', async ({
  browser,
}) => {
  // This journey waits out *two* full outbox drains — once for the routine before the network is
  // cut, once for the session after it returns — and each needs 75s because `useSyncLoop` polls on
  // a 60s interval. That alone exceeds the 120s default in `playwright.config.ts`, which was sized
  // for `offline-routine.spec.ts` and its single drain. Raised here rather than globally so the
  // sibling journey keeps its tighter budget and stays able to fail fast.
  test.setTimeout(240_000)

  // Unique per run. `global-setup.ts` seeds one account and deliberately reuses it, so every run
  // and every retry leaves its routine behind on the server. A fixed name therefore matches more
  // rows each time — this resolved to 2, then 3, then 4 buttons across one run's retries before
  // the name was made unique, which is a test that gets *less* reliable the more it is run.
  const routineName = `Push Day ${crypto.randomUUID().slice(0, 8)}`

  // given: a signed-in, installed app with the network up, and a routine with one exercise
  const context = await browser.newContext()
  const page = await context.newPage()
  await signIn(page)

  // C4 (see offline-routine.spec.ts): the service worker must have taken control before the
  // network is cut below, or the offline navigations further down have nothing to serve them.
  await page.waitForFunction(() => navigator.serviceWorker.controller !== null)

  await page.getByRole('link', { name: '+ New routine', exact: true }).click()
  await page.getByLabel('Name').fill(routineName)
  await page.getByRole('button', { name: '+ Add exercise', exact: true }).click()
  const picker = page.getByRole('dialog', { name: 'Add exercise', exact: true })
  await picker.getByRole('searchbox', { name: 'Search exercises' }).fill('Barbell Squat')
  // Generous timeout, not arbitrary: the exercise catalogue is a change-feed mirror (CLAUDE.md),
  // pulled into IndexedDB after sign-in — this button exists only once that pull has landed, and
  // right after a fresh login is exactly when it might not have yet.
  //
  // `.first()` is deliberate. Playwright matches an accessible name as a case-insensitive
  // *substring* by default, and free-exercise-db carries several squat variants ("Barbell Squat To
  // A Bench", "Front Barbell Squat", …), so this resolved to four buttons on its first real CI run.
  // The journey needs *an* exercise on the routine, never a particular one, so taking the first
  // match is honest; pinning one exact catalogue name would couple this test to the contents of a
  // public-domain feed that is re-imported weekly and can change under it.
  await picker.getByRole('button', { name: 'Barbell Squat' }).first().click({ timeout: 15_000 })
  await page.getByRole('button', { name: 'Save' }).click()
  await expect(page.getByText(routineName)).toBeVisible()

  // Every write goes through the outbox first, even online (CLAUDE.md), so the banner must
  // actually appear before it can be asserted hidden below — `toBeHidden()` alone would pass
  // just as well for an indicator that never rendered at all.
  await expect(page.getByText(/change saved on this device/)).toBeVisible()

  // The routine's own create must have reached the server before the network is cut, or there is
  // nothing for the composed-offline session below to link back to once it, in turn, syncs.
  //
  // 75s, matching `offline-routine.spec.ts`, and generous on purpose rather than arbitrary:
  // `useSyncLoop`'s `POLL_INTERVAL_MS` is 60s, so any drain budget shorter than one full poll can
  // expire before the loop has even tried. This was 30s on the spec's first real CI run and failed
  // for exactly that reason — the app was healthy, the deadline simply fell inside a poll gap.
  await expect(page.getByText(/change saved on this device/)).toBeHidden({ timeout: 75_000 })

  // when: the network goes away and a session is started from that routine
  await context.setOffline(true)
  await page.getByRole('button', { name: routineName }).click()
  await page.getByRole('dialog', { name: `Start ${routineName}`, exact: true })
    .getByRole('button', { name: `Start ${routineName}`, exact: true }).click()
  await finishStartingSession(page)

  // then: it is composed and on screen with no network at all, opened in Focus on its live set
  // (UI phase 3: a DRAFT session opens in Focus)
  await expect(page.getByRole('button', { name: 'Log set 1' })).toBeVisible()
  await expect(page).toHaveURL(/\/sessions\/[0-9a-f-]{36}$/)
  const sessionId = /\/sessions\/([0-9a-f-]{36})$/.exec(page.url())?.[1]
  if (sessionId === undefined) {
    throw new Error(`Could not read the composed session's id out of ${page.url()}`)
  }

  // and: a set is logged and the session completed, still offline
  // The weight is entered in its sheet (UI phase 2, R8) and written to the set by Use.
  await page.getByRole('button', { name: /^Weight \(kg\):/ }).click()
  await page.getByRole('dialog').getByLabel('Weight (kg)').fill('62.5')
  await page.getByRole('button', { name: 'Use 62.5 kg' }).click()
  await page.getByRole('button', { name: 'Log set 1' }).click()
  // Logging the session's last set switches to List, where Complete session lives.
  await page.getByRole('button', { name: 'Complete session' }).click()

  // The completion must be *observable* before the tab closes. `completeSession` is fired and not
  // awaited by its click handler (`void completeSession(…)` in SessionPage), and it does an async
  // Dexie read before its write, so closing the page in the next breath can tear the context down
  // mid-transaction and lose the write entirely — leaving the session DRAFT with nothing queued,
  // which is what this journey then fails on 90 seconds later at the server assertion, far from
  // the cause.
  //
  // `Reopen` replaces `Complete session` exactly when `status === 'COMPLETED'` reaches the mirror,
  // so waiting for it is the narrowest possible proof that the local write committed. It also
  // closes a real hole: the test previously asserted nothing at all about the click having worked,
  // so a completion that silently no-opped could only ever be caught indirectly, at the end.
  await expect(page.getByRole('button', { name: 'Reopen' })).toBeVisible()

  // and: it survives the tab closing and reopening while still offline
  await page.close()
  const reopened = await context.newPage()
  await gotoOffline(reopened, `/sessions/${sessionId}`)
  // A completed session renders List, its sets as text.
  await expect(reopened.getByText('62.5 kg', { exact: true })).toBeVisible()

  // and: the queued mutations are still visibly there, offline — the same visible-before-hidden
  // shape offline-routine.spec.ts uses, so a broken `OfflineIndicator` or an outbox that never
  // drains cannot pass this journey by `toBeHidden()` matching an element that was never rendered.
  await expect(reopened.getByText(/change saved on this device/)).toBeVisible()

  // History filters the mirrored session offline through its sheet and keeps the filter in the URL.
  await reopened.getByRole('link', { name: '← History', exact: true }).click()
  await reopened.getByRole('button', { name: 'Filters', exact: true }).click()
  const filters = reopened.getByRole('dialog', { name: 'Filters', exact: true })
  await filters.getByLabel('Routine', { exact: true }).selectOption({ label: routineName })
  await filters.getByRole('button', { name: 'Show sessions', exact: true }).click()
  await expect(reopened.getByRole('button', { name: 'Clear routine filter' })).toBeVisible()
  await expect(reopened).toHaveURL(/routineId=/)
  await reopened.locator(`a[href="/sessions/${sessionId}"]`).click()
  await expect(reopened.getByText('62.5 kg', { exact: true })).toBeVisible()

  // when: the network comes back and the outbox drains
  //
  // `reopened` was created after `context.setOffline(true)` already applied, so — per the same CDP
  // artifact documented beside the equivalent assertion in offline-routine.spec.ts —
  // `navigator.onLine` on this page never transitions and fires no `online` event; the sync loop's
  // 60-second visibility poll is what actually drains this outbox, hence the generous timeout.
  await context.setOffline(false)
  await expect(reopened.getByText(/change saved on this device/)).toBeHidden({ timeout: 75_000 })

  // then: the server holds it, completed, carrying the routine it came from
  //
  // The app itself never puts a token in localStorage — `TokenStore` keeps it in IndexedDB
  // (web/src/db/tokens.ts) — so a direct API assertion gets its own token the same way
  // global-setup.ts does: by calling the real login endpoint.
  const login = await reopened.request.post(`${API_BASE_URL}/auth/login`, {
    data: { email: EMAIL, password: PASSWORD },
  })
  const { accessToken } = (await login.json()) as { accessToken: string }

  const detail = await reopened.request.get(`${API_BASE_URL}/workout-sessions/${sessionId}`, {
    headers: { Authorization: `Bearer ${accessToken}` },
  })
  const body = (await detail.json()) as {
    status: string
    routineId: string | null
    exercises: { sets: { weightKg: number }[] }[]
  }
  expect(body.status).toBe('COMPLETED')
  expect(body.routineId).not.toBeNull()

  // `weightKg` is a bare BigDecimal with no STRING shape override, so Jackson writes it as a JSON
  // number (62.5), not the string '62.50' — asserting the numeric value, not its formatting.
  const loggedWeight = body.exercises[0]?.sets[0]?.weightKg
  expect(Number(loggedWeight)).toBe(62.5)

  // and: the same authenticated server copy can be downloaded as the human-readable CSV profile.
  // This is deliberately an APIRequestContext assertion: browser download behaviour is native,
  // while the contract at risk is the response header and the exact fourteen-column first line.
  const exported = await reopened.request.get(
    `${API_BASE_URL}/export/sessions?format=CSV&profile=SUMMARY`,
    { headers: { Authorization: `Bearer ${accessToken}` } },
  )
  expect(exported.ok()).toBe(true)
  expect(exported.headers()['content-disposition']).toBe(
    'attachment; filename="reprise-sessions-all_all.csv"',
  )
  const [header] = (await exported.text()).split(/\r?\n/, 1)
  expect(header).toBe(
    'performed_on,place,exercise_name,set_index,set_type,reps,weight_kg,per_side,rir,rpe,' +
      'set_duration_seconds,distance_km,is_completed,session_note',
  )

  await context.close()
})
