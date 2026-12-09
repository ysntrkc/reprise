import { expect, test } from '@playwright/test'
import { finishStartingSession, signIn } from './helpers'
import { API_BASE_URL, EMAIL, PASSWORD } from './credentials'

type RoutineExercise = {
  customName?: string
  exerciseId?: string
  targetSets?: number
  targetReps?: string
  targetRestSeconds?: number
  targetWeightKg?: number
  targetSetReps?: string[]
  targetSetWeightsKg?: (number | null)[]
}
type Routine = { name: string; version: number; exercises: RoutineExercise[] }

async function apiToken(): Promise<string> {
  const response = await fetch(`${API_BASE_URL}/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ email: EMAIL, password: PASSWORD }),
  })
  if (!response.ok) throw new Error(`e2e sign-in failed: ${response.status}`)
  return ((await response.json()) as { accessToken: string }).accessToken
}

const authorised = (token: string) => ({ 'Content-Type': 'application/json', Authorization: `Bearer ${token}` })

async function readRoutine(token: string, id: string): Promise<Routine> {
  const response = await fetch(`${API_BASE_URL}/routines/${id}`, { headers: authorised(token) })
  if (!response.ok) throw new Error(`reading the routine failed: ${response.status}`)
  return (await response.json()) as Routine
}

test('should_preservePerSetTargetsAndProgressPyramid_when_composedFromRoutine', async ({
  browser,
}) => {
  // Outbox sync drain after routine creation can take up to 75 s (60 s poll interval).
  test.setTimeout(240_000)
  const suffix = crypto.randomUUID().slice(0, 8)
  const routineName = `Pyramid Day ${suffix}`
  // History is keyed by exerciseId, and the shared e2e database already holds history for the
  // catalogue lifts, so a custom exercise unique to this run is the one with none: starting weights apply.
  const exerciseName = `Pyramid Press ${suffix}`
  const token = await apiToken()
  const created = await fetch(`${API_BASE_URL}/exercises`, {
    method: 'POST',
    headers: authorised(token),
    body: JSON.stringify({ name: exerciseName, defaultKind: 'STRENGTH', equipment: 'barbell' }),
  })
  if (!created.ok) throw new Error(`creating the exercise failed: ${created.status}`)

  // given: a signed-in app with the service worker active and exercises mirrored
  const context = await browser.newContext()
  const page = await context.newPage()
  await signIn(page)
  await page.waitForFunction(() => navigator.serviceWorker.controller !== null)
  await page.waitForFunction(async () => {
    return await new Promise<boolean>((resolve) => {
      const open = indexedDB.open('reprise')
      open.onsuccess = () => {
        const database = open.result
        const countReq = database.transaction('exercises').objectStore('exercises').count()
        countReq.onsuccess = () => {
          database.close()
          resolve(countReq.result > 0)
        }
        countReq.onerror = () => {
          database.close()
          resolve(false)
        }
      }
    })
  }, { timeout: 30_000 })

  // when: the network is cut and a routine is created offline with per-set targets (12/10/8 at 60/65/70)
  await context.setOffline(true)
  await page.getByRole('link', { name: '+ New routine', exact: true }).click()
  await page.getByLabel('Name').fill(routineName)
  // A new routine defaults to the place of the newest session, and the shared e2e account's newest
  // session may sit at another journey's pound rack, whose ladder would replace the default step.
  await page.getByLabel('Place').selectOption({ label: 'No place' })

  await page.getByRole('button', { name: '+ Add exercise', exact: true }).click()
  const picker = page.getByRole('dialog', { name: 'Add exercise', exact: true })
  await picker.getByRole('searchbox', { name: 'Search exercises' }).fill(exerciseName)
  await picker.getByRole('button', { name: `${exerciseName} barbell`, exact: true }).click({ timeout: 15_000 })

  // Add set twice -> 3 sets total
  await page.getByRole('button', { name: 'Add set', exact: true }).click()
  await page.getByRole('button', { name: 'Add set', exact: true }).click()

  // Type reps 12, 10, 8 (first commit fills down to sets 2 and 3; then override 2 and 3)
  await page.getByLabel('Set 1 reps').fill('12')
  await page.getByLabel('Set 1 reps').press('Enter')
  await page.getByLabel('Set 2 reps').fill('10')
  await page.getByLabel('Set 2 reps').press('Enter')
  await page.getByLabel('Set 3 reps').fill('8')
  await page.getByLabel('Set 3 reps').press('Enter')

  // Type starting weights 60, 65, 70 (first commit fills down to sets 2 and 3; then override 2 and 3)
  await page.getByLabel('Set 1 starting weight').fill('60')
  await page.getByLabel('Set 1 starting weight').press('Enter')
  await page.getByLabel('Set 2 starting weight').fill('65')
  await page.getByLabel('Set 2 starting weight').press('Enter')
  await page.getByLabel('Set 3 starting weight').fill('70')
  await page.getByLabel('Set 3 starting weight').press('Enter')

  // Save offline and verify mutation queued in outbox
  await page.getByRole('button', { name: 'Save', exact: true }).click()
  await expect(page.getByText(routineName)).toBeVisible()
  await expect(page.getByText(/change saved on this device/)).toBeVisible()

  // when: network reconnects and outbox drains
  await context.setOffline(false)
  await expect(page.getByText(/change saved on this device/)).toBeHidden({ timeout: 75_000 })

  // then: the API copy holds targetSets 3, targetSetReps ["12","10","8"], targetSetWeightsKg [60,65,70]
  await page.getByRole('button', { name: routineName }).click()
  const startDialog = page.getByRole('dialog', { name: `Start ${routineName}`, exact: true })
  await expect(startDialog).toBeVisible()

  const editLink = startDialog.getByRole('link', { name: 'Edit', exact: true })
  const href = await editLink.getAttribute('href')
  const routineId = href?.replace('/routines/', '')
  if (!routineId) throw new Error(`Could not read routineId from edit link href: ${href}`)

  const serverRoutine = await readRoutine(token, routineId)
  const routineExercise = serverRoutine.exercises[0]
  expect(routineExercise?.targetSets).toBe(3)
  expect(routineExercise?.targetSetReps).toEqual(['12', '10', '8'])
  expect(routineExercise?.targetSetWeightsKg?.map(Number)).toEqual([60, 65, 70])

  // when: a session is started from the routine on Today
  await startDialog.getByRole('button', { name: `Start ${routineName}`, exact: true }).click()
  await finishStartingSession(page)
  await expect(page.getByRole('button', { name: 'Log set 1' })).toBeVisible()

  // then: the session header reads the frozen plan (12 / 10 / 8) and sets show 60/65/70 kg starting weights
  await expect(page.getByText(/^12 \/ 10 \/ 8 · rest/)).toBeVisible()
  await expect(page.getByRole('button', { name: /^Weight \(kg\): 60/ })).toBeVisible()
  await expect(page.getByRole('spinbutton', { name: 'Reps' })).toHaveValue('12')
  await expect(page.getByText('65 kg · 10 reps')).toBeVisible()
  await expect(page.getByText('70 kg · 8 reps')).toBeVisible()

  // when: every set is logged at its target reps (12, 10, 8) and completed
  const skipButton = page.getByRole('button', { name: 'Skip' })

  // Log set 1 with 60 kg at 12 reps
  await page.getByRole('button', { name: 'Log set 1' }).click()
  await expect(skipButton).toBeVisible()
  await skipButton.click()

  // Log set 2 with 65 kg at 10 reps
  await expect(page.getByRole('button', { name: 'Log set 2' })).toBeVisible()
  await page.getByRole('button', { name: 'Log set 2' }).click()
  await expect(skipButton).toBeVisible()
  await skipButton.click()

  // Log set 3 with 70 kg at 8 reps
  await expect(page.getByRole('button', { name: 'Log set 3' })).toBeVisible()
  await page.getByRole('button', { name: 'Log set 3' }).click()

  // Completing the last set automatically switches to List view
  await page.getByRole('button', { name: 'Complete session' }).click()
  await expect(page.getByRole('button', { name: 'Reopen' })).toBeVisible()

  // then: completing opens the finish summary, whose Save as routine sheet shows 12 / 10 / 8
  const summary = page.getByRole('dialog').filter({ hasText: 'Session complete' })
  await expect(summary).toBeVisible()
  await summary.getByRole('button', { name: 'Save as routine', exact: true }).click()
  const saveSheet = page.getByRole('dialog', { name: 'Save as routine', exact: true })
  await expect(saveSheet).toBeVisible()
  await expect(saveSheet.getByText(/12 \/ 10 \/ 8/)).toBeVisible()
  await saveSheet.getByRole('button', { name: 'Cancel', exact: true }).click()
  await expect(saveSheet).toBeHidden()

  // when: another session is started from the same routine
  await page.getByRole('link', { name: '← History', exact: true }).click()
  await page.getByRole('link', { name: 'Train', exact: true }).click()
  await expect(page.getByRole('heading', { name: 'Today', exact: true })).toBeVisible()

  await page.getByRole('button', { name: routineName }).click()
  const secondStartDialog = page.getByRole('dialog', { name: `Start ${routineName}`, exact: true })
  await expect(secondStartDialog).toBeVisible()
  await secondStartDialog.getByRole('button', { name: `Start ${routineName}`, exact: true }).click()
  await finishStartingSession(page)

  // then: pyramid progression advances each set one step (+2.5 kg default barbell step) to 62.5 / 67.5 / 72.5 kg
  await expect(page.getByRole('button', { name: 'Log set 1' })).toBeVisible()
  await expect(page.getByText(/^12 \/ 10 \/ 8 · rest/)).toBeVisible()
  await expect(page.getByText(/\+2\.5 kg each set/)).toBeVisible()
  await expect(page.getByRole('button', { name: /^Weight \(kg\): 62\.5/ })).toBeVisible()
  await expect(page.getByRole('spinbutton', { name: 'Reps' })).toHaveValue('12')
  await expect(page.getByText('67.5 kg · 10 reps')).toBeVisible()
  await expect(page.getByText('72.5 kg · 8 reps')).toBeVisible()

  await context.close()
})
