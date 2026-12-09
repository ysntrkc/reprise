import { expect, test, type Browser } from '@playwright/test'
import { signIn } from './helpers'
import { API_BASE_URL, EMAIL, PASSWORD } from './credentials'

type RoutineExercise = { customName?: string; targetSets?: number; targetReps?: string; targetSetReps?: string[]; targetRestSeconds?: number; targetWeightKg?: number }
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
const working = (reps: number, restSeconds: number, setIndex: number) =>
  ({ setIndex, setType: 'WORKING', reps, weightKg: 100, restSeconds, completed: true })

/**
 * A routine and a completed session started from it, seeded over the API as save-as-routine.spec.ts
 * does. The session changed the plan: a fourth deadlift set, bench press added, box squat dropped.
 * Custom names keep the journey off the catalogue.
 */
async function seed(token: string, routineName: string): Promise<{ routineId: string; sessionId: string }> {
  const routineId = crypto.randomUUID()
  const routine = await fetch(`${API_BASE_URL}/routines`, {
    method: 'POST',
    headers: authorised(token),
    body: JSON.stringify({
      id: routineId,
      name: routineName,
      exercises: [
        { id: crypto.randomUUID(), customName: 'Trap bar deadlift', orderIndex: 0, targetSets: 3, targetReps: '8-12', targetRestSeconds: 120, targetWeightKg: 60 },
        { id: crypto.randomUUID(), customName: 'Box squat', orderIndex: 1, targetSets: 3, targetReps: '5' },
      ],
    }),
  })
  if (!routine.ok) throw new Error(`seeding a routine failed: ${routine.status} ${await routine.text()}`)

  const now = new Date()
  const session = await fetch(`${API_BASE_URL}/workout-sessions`, {
    method: 'POST',
    headers: authorised(token),
    body: JSON.stringify({
      performedOn: now.toISOString().slice(0, 10),
      status: 'COMPLETED',
      startedAt: new Date(now.getTime() - 3_600_000).toISOString(),
      completedAt: now.toISOString(),
      routineId,
      exercises: [
        { customName: 'Trap bar deadlift', orderIndex: 0, sets: [
          { setIndex: 0, setType: 'WARMUP', reps: 10, weightKg: 60, restSeconds: 60, completed: true },
          working(10, 120, 1), working(10, 120, 2), working(9, 120, 3), working(8, 120, 4),
        ] },
        { customName: 'Floor press', orderIndex: 1, sets: [working(10, 90, 0), working(10, 90, 1), working(8, 90, 2)] },
      ],
    }),
  })
  if (!session.ok) throw new Error(`seeding a session failed: ${session.status} ${await session.text()}`)
  return { routineId, sessionId: ((await session.json()) as { id: string }).id }
}

async function readRoutine(id: string): Promise<Routine> {
  const response = await fetch(`${API_BASE_URL}/routines/${id}`, { headers: authorised(await apiToken()) })
  if (!response.ok) throw new Error(`reading the routine failed: ${response.status}`)
  return (await response.json()) as Routine
}

/** Opens the session on a signed-in phone and waits until its routine has been pulled. */
async function openSession(browser: Browser, sessionId: string, routineName: string) {
  const context = await browser.newContext()
  const page = await context.newPage()
  await signIn(page)
  await page.waitForFunction(() => navigator.serviceWorker.controller !== null)
  await page.goto(`/sessions/${sessionId}`)
  const update = page.getByRole('button', { name: `Update ${routineName}`, exact: true })
  await expect(update).toBeVisible({ timeout: 30_000 })
  return { context, page, update }
}

test('should_updateTheRoutineFromASession_when_thereIsNoNetwork', async ({ browser }) => {
  // Two drains of the outbox can each take a 60 s poll (see offline-session.spec.ts).
  test.setTimeout(240_000)
  const routineName = `Pull Day ${crypto.randomUUID().slice(0, 8)}`

  // given: a routine and a completed session from it, pulled to a signed-in phone
  const { routineId, sessionId } = await seed(await apiToken(), routineName)
  const { context, page, update } = await openSession(browser, sessionId, routineName)

  // when: the network goes and the routine is updated from the session
  await context.setOffline(true)
  await update.click()
  const sheet = page.getByRole('dialog', { name: `Update ${routineName}`, exact: true })
  await expect(sheet.getByText('sets 3 → 4')).toBeVisible()
  await expect(sheet.getByText('4 × 8–12 · rest 2:00')).toBeVisible()
  await expect(sheet.getByText('New', { exact: true })).toBeVisible()
  await expect(sheet.getByText('10 / 10 / 8 · rest 1:30')).toBeVisible()
  await expect(sheet.getByText('Box squat')).toBeVisible()
  await sheet.getByRole('button', { name: 'Update routine', exact: true }).click()

  // then: the routine opens in the editor, updated on the phone and waiting to send
  await expect(page).toHaveURL(new RegExp(`/routines/${routineId}$`))
  await expect(page.getByRole('status').filter({ hasText: 'Updated from your session on' })).toBeVisible()
  await expect(page.getByText(/change saved on this device/)).toBeVisible()

  // when: the network comes back and the outbox drains
  await context.setOffline(false)
  await expect(page.getByText(/change saved on this device/)).toBeHidden({ timeout: 75_000 })

  // then: the server's routine follows the session's structure and keeps its plan
  const routine = await readRoutine(routineId)
  expect(routine.name).toBe(routineName)
  expect(routine.exercises.map((e) => e.customName)).toEqual(['Trap bar deadlift', 'Floor press'])
  expect(routine.exercises[0]).toMatchObject({ targetSets: 4, targetReps: '8-12', targetRestSeconds: 120, targetWeightKg: 60 })
  expect(routine.exercises[1]).toMatchObject({ targetSets: 3, targetSetReps: ['10', '10', '8'], targetRestSeconds: 90 })
  expect(routine.exercises[1]?.targetReps).toBeUndefined()
  expect(routine.exercises[1]?.targetWeightKg).toBeUndefined()

  await context.close()
})

test('should_offerBothCopies_when_theRoutineChangedOnAnotherDevice', async ({ browser }) => {
  test.setTimeout(240_000)
  const routineName = `Pull Day ${crypto.randomUUID().slice(0, 8)}`

  // given: the phone has pulled the routine, then loses the network
  const { routineId, sessionId } = await seed(await apiToken(), routineName)
  const { context, page, update } = await openSession(browser, sessionId, routineName)
  await context.setOffline(true)

  // and: another device renames the routine on the server
  const server = await readRoutine(routineId)
  const renamed = await fetch(`${API_BASE_URL}/routines/${routineId}`, {
    method: 'PUT',
    headers: { ...authorised(await apiToken()), 'If-Match': String(server.version) },
    body: JSON.stringify({ name: `${routineName} (desk)`, exercises: server.exercises }),
  })
  expect(renamed.ok).toBe(true)

  // when: the phone updates the routine from the session and reconnects
  await update.click()
  await page.getByRole('dialog', { name: `Update ${routineName}`, exact: true })
    .getByRole('button', { name: 'Update routine', exact: true }).click()
  await expect(page).toHaveURL(new RegExp(`/routines/${routineId}$`))
  await context.setOffline(false)

  // then: nothing is overwritten silently; the conflict offers both copies
  await expect(page.getByText('This routine changed in two places.')).toBeVisible({ timeout: 75_000 })
  await expect(page.getByRole('button', { name: 'Keep mine' })).toBeVisible()
  await expect(page.getByRole('button', { name: 'Keep theirs' })).toBeVisible()
  expect((await readRoutine(routineId)).name).toBe(`${routineName} (desk)`)

  await context.close()
})
