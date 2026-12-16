import { expect, test } from '@playwright/test'
import { signIn } from './helpers'
import { API_BASE_URL, EMAIL, PASSWORD } from './credentials'

type LoginResponse = { accessToken: string }
type ExercisePage = { items: { id: string; name: string }[] }

/**
 * Seeds a completed session through the API rather than through the UI.
 *
 * The UI path would cost two 75-second outbox drains before the first assertion — the journey is
 * about the Stats screen, and the offline write path already has three journeys of its own.
 *
 * Two field values are load-bearing and neither is obvious: a `COMPLETED` session must carry
 * `completedAt` (BR-02, enforced as a 422 by `SessionFieldWriter.requireCompletionInvariant`), and
 * a set must carry `completed: true` or the analytics query excludes it and every number here is
 * empty. `setType` is `WORKING`, not "NORMAL": `SetType` has no such constant.
 */
async function seedCompletedSession(): Promise<{ id: string; name: string }> {
  const loginResponse = await fetch(`${API_BASE_URL}/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ email: EMAIL, password: PASSWORD }),
  })
  if (!loginResponse.ok) throw new Error(`e2e sign-in failed: ${loginResponse.status}`)
  const { accessToken } = (await loginResponse.json()) as LoginResponse
  const authorised = { 'Content-Type': 'application/json', Authorization: `Bearer ${accessToken}` }

  const searchResponse = await fetch(`${API_BASE_URL}/exercises?q=deadlift&limit=1`, {
    headers: authorised,
  })
  if (!searchResponse.ok) throw new Error(`exercise search failed: ${searchResponse.status}`)
  const [exercise] = ((await searchResponse.json()) as ExercisePage).items
  if (exercise === undefined) throw new Error('the catalogue holds no deadlift to chart')

  const now = new Date()
  const created = await fetch(`${API_BASE_URL}/workout-sessions`, {
    method: 'POST',
    headers: authorised,
    body: JSON.stringify({
      performedOn: now.toISOString().slice(0, 10),
      status: 'COMPLETED',
      completedAt: now.toISOString(),
      exercises: [
        {
          exerciseId: exercise.id,
          orderIndex: 0,
          sets: [
            { setIndex: 0, setType: 'WORKING', reps: 5, weightKg: 100, completed: true },
          ],
        },
      ],
    }),
  })
  if (!created.ok) throw new Error(`seeding a session failed: ${created.status} ${await created.text()}`)

  return exercise
}

test('should_chartACompletedSessionAndKeepItOffline_when_statsIsOpened', async ({ browser }) => {
  // given: one completed session with a weighted working set
  const exercise = await seedCompletedSession()

  const context = await browser.newContext()
  const page = await context.newPage()
  await signIn(page)

  // C4 (see offline-routine.spec.ts): the service worker must be in control before the network
  // is cut, or the offline navigation below has nothing to serve it.
  await page.waitForFunction(() => navigator.serviceWorker.controller !== null)

  // when: the Stats tab is opened
  // `exact` because the detail screen's "All stats" link also contains the word.
  await page.getByRole('link', { name: 'Stats', exact: true }).click()
  await expect(page.getByRole('heading', { name: 'Stats' })).toBeVisible()

  // then: the exercise is on the board, and its chart draws
  const row = page.locator(`a[href="/stats/${exercise.id}"]`)
  await expect(row).toBeVisible({ timeout: 30_000 })
  await row.click()
  await expect(page.getByRole('img', { name: /^e1RM/ })).toBeVisible({ timeout: 30_000 })

  // when: the network goes away and the screen is left and returned to
  await context.setOffline(true)
  await page.getByRole('link', { name: 'Train' }).click()
  await expect(page.getByRole('heading', { name: 'Today', exact: true })).toBeVisible()
  await page.goBack()

  // then: the chart loaded earlier this launch is still there, stamped with when it was true.
  // Either stamp satisfies this — the paused "Offline · as of" or, if the app decided it was
  // online and the request failed at the network, "Couldn't refresh · as of".
  await expect(page.getByText(/as of \d{2}:\d{2}/)).toBeVisible({ timeout: 15_000 })
  await expect(page.getByRole('img', { name: /^e1RM/ })).toBeVisible()

  // Recovery opens cold from the mirror; unlike the chart it was never visited online.
  await page.getByRole('link', { name: 'Train' }).click()
  await page.getByRole('link', { name: 'Recovery map' }).click()
  await expect(page).toHaveURL('/stats/recovery')
  const back = page.getByRole('group', { name: 'Back' })
  const muscle = page.getByRole('list', { name: 'Muscles' }).getByRole('button', { name: /^Hamstrings/ })
  await back.getByRole('button', { name: /^Hamstrings:/ }).press('Space')
  await expect(muscle).toBeFocused()
  await expect(muscle).toHaveAttribute('aria-pressed', 'true')

  await context.close()
})
