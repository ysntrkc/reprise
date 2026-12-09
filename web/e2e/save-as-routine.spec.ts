import { expect, test } from '@playwright/test'
import { signIn } from './helpers'
import { API_BASE_URL, EMAIL, PASSWORD } from './credentials'

type ExercisePage = { items: { id: string; name: string }[] }

async function apiToken(): Promise<string> {
  const response = await fetch(`${API_BASE_URL}/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ email: EMAIL, password: PASSWORD }),
  })
  if (!response.ok) throw new Error(`e2e sign-in failed: ${response.status}`)
  return ((await response.json()) as { accessToken: string }).accessToken
}

/**
 * A completed session with a warm-up and two working sets of different reps, seeded over the API as
 * stats.spec.ts does: the journey is about saving it as a routine, and logging it through the UI
 * would cost two outbox drains before the first assertion. The note is unique per run, so it is the
 * name the sheet must suggest (spec 2026-10-17 §6.1).
 */
async function seedCompletedSession(token: string, note: string): Promise<string> {
  const authorised = { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` }
  const search = await fetch(`${API_BASE_URL}/exercises?q=deadlift&limit=1`, { headers: authorised })
  if (!search.ok) throw new Error(`exercise search failed: ${search.status}`)
  const [exercise] = ((await search.json()) as ExercisePage).items
  if (exercise === undefined) throw new Error('the catalogue holds no deadlift')

  const now = new Date()
  const created = await fetch(`${API_BASE_URL}/workout-sessions`, {
    method: 'POST',
    headers: authorised,
    body: JSON.stringify({
      performedOn: now.toISOString().slice(0, 10),
      status: 'COMPLETED',
      completedAt: now.toISOString(),
      note,
      exercises: [{
        exerciseId: exercise.id,
        orderIndex: 0,
        sets: [
          { setIndex: 0, setType: 'WARMUP', reps: 12, weightKg: 60, restSeconds: 60, completed: true },
          { setIndex: 1, setType: 'WORKING', reps: 8, weightKg: 100, restSeconds: 90, completed: true },
          { setIndex: 2, setType: 'WORKING', reps: 6, weightKg: 110, restSeconds: 90, completed: true },
        ],
      }],
    }),
  })
  if (!created.ok) throw new Error(`seeding a session failed: ${created.status} ${await created.text()}`)
  return ((await created.json()) as { id: string }).id
}

test('should_saveACompletedSessionAsANewRoutine_when_thereIsNoNetwork', async ({ browser }) => {
  // Two drains of the outbox can each take a 60 s poll (see offline-session.spec.ts).
  test.setTimeout(240_000)
  const suffix = crypto.randomUUID().slice(0, 8)
  const note = `Heavy pulls ${suffix}`
  const routineName = `Saved Routine ${suffix}`

  // given: a completed session on the server, pulled to a signed-in phone
  const token = await apiToken()
  const sessionId = await seedCompletedSession(token, note)
  const context = await browser.newContext()
  const page = await context.newPage()
  await signIn(page)
  await page.waitForFunction(() => navigator.serviceWorker.controller !== null)
  await page.goto(`/sessions/${sessionId}`)
  const save = page.getByRole('button', { name: 'Save as routine', exact: true })
  await expect(save).toBeVisible({ timeout: 30_000 })

  // when: the network goes and the session is saved as a routine under a new name
  await context.setOffline(true)
  await save.click()
  const sheet = page.getByRole('dialog', { name: 'Save as routine', exact: true })
  const name = sheet.getByLabel('Name', { exact: true })
  await expect(name).toHaveValue(note)
  // Warm-up left out, reps that varied become a range, the shared rest carried.
  await expect(sheet.getByText('8 / 6 · rest 1:30')).toBeVisible()
  await name.fill(routineName)
  await sheet.getByRole('button', { name: 'Save routine', exact: true }).click()

  // then: the new routine opens in the editor, saved on the phone and waiting to send
  await expect(page).toHaveURL(/\/routines\/[0-9a-f-]{36}$/)
  const routineId = /\/routines\/([0-9a-f-]{36})$/.exec(page.url())?.[1]
  if (routineId === undefined) throw new Error(`Could not read the routine id out of ${page.url()}`)
  await expect(page.getByRole('status').filter({ hasText: 'Saved from your session on' })).toBeVisible()
  await expect(page.getByText(/change saved on this device/)).toBeVisible()

  // when: the network comes back and the outbox drains
  await context.setOffline(false)
  await expect(page.getByText(/change saved on this device/)).toBeHidden({ timeout: 75_000 })

  // then: the server holds the routine with the session's structure and no weights
  const response = await fetch(`${API_BASE_URL}/routines/${routineId}`, {
    headers: { Authorization: `Bearer ${await apiToken()}` },
  })
  expect(response.ok).toBe(true)
  const routine = (await response.json()) as {
    name: string
    exercises: { targetSets?: number; targetReps?: string; targetSetReps?: string[]; targetRestSeconds?: number; targetWeightKg?: number }[]
  }
  expect(routine.name).toBe(routineName)
  expect(routine.exercises).toHaveLength(1)
  expect(routine.exercises[0]).toMatchObject({ targetSets: 2, targetSetReps: ['8', '6'], targetRestSeconds: 90 })
  expect(routine.exercises[0]?.targetWeightKg).toBeUndefined()

  await context.close()
})
