import { expect, test, type APIRequestContext } from '@playwright/test'
import { finishStartingSession, signIn } from './helpers'
import type { components } from '../src/api/types'
import { API_BASE_URL, EMAIL, PASSWORD } from './credentials'

type Change = components['schemas']['ChangeResponse']
type Entry = components['schemas']['SymptomEntryPayload']
type Issue = components['schemas']['SymptomIssuePayload']

async function readSymptoms(
  request: APIRequestContext,
  accessToken: string,
): Promise<Change[]> {
  const changes: Change[] = []
  let cursor: string | undefined

  for (;;) {
    const params = new URLSearchParams({
      types: 'SYMPTOM_ENTRY,SYMPTOM_ISSUE',
      limit: '200',
      full: String(cursor == null),
    })
    if (cursor != null) params.set('cursor', cursor)

    const response = await request.get(`${API_BASE_URL}/sync/pull?${params}`, {
      headers: { Authorization: `Bearer ${accessToken}` },
    })
    expect(response.ok()).toBe(true)
    const body = (await response.json()) as components['schemas']['PullResponse']
    changes.push(...(body.changes ?? []))
    if (!body.hasMore) return changes
    if (body.nextCursor == null) throw new Error('Missing continuation cursor')
    cursor = body.nextCursor
  }
}

test('should_preserveSessionAndIssueLinks_when_aQuickAddedSymptomSyncsAfterReconnect', async ({
  browser,
}) => {
  test.setTimeout(240_000)
  const suffix = crypto.randomUUID()
  const description = `Offline shoulder discomfort ${suffix}`
  const title = `Shoulder recovery ${suffix}`
  const exerciseName = `Carry ${suffix}`
  const context = await browser.newContext()

  try {
    // Given: the installed app is signed in and its service worker controls the page.
    const page = await context.newPage()
    await signIn(page)
    await page.waitForFunction(() => navigator.serviceWorker.controller != null)

    // When: create a session, exercise, issue and linked symptom with no network.
    await context.setOffline(true)
    await page.getByRole('button', { name: 'Empty session', exact: true }).click()
    await page.getByRole('dialog', { name: 'Start session', exact: true })
      .getByRole('button', { name: 'Start session', exact: true }).click()
    await finishStartingSession(page)
    await expect(page.getByRole('button', { name: 'Complete session' })).toBeVisible()

    const sessionId = /\/sessions\/([0-9a-f-]{36})$/.exec(page.url())?.[1]
    if (sessionId == null) throw new Error(`Missing session id: ${page.url()}`)
    const sessionUrl = page.url()

    await page.getByRole('button', { name: 'Add exercise', exact: true }).click()
    const picker = page.getByRole('dialog', { name: 'Add exercise', exact: true })
    await picker.getByRole('searchbox', { name: 'Search exercises' }).fill(exerciseName)
    await picker.getByRole('button', { name: `Add “${exerciseName}” by name` }).click()
    await page.getByRole('button', { name: exerciseName, exact: true }).click()

    await page.getByRole('button', { name: `Record a symptom for ${exerciseName}` }).click()
    const sheet = page.getByRole('dialog', { name: 'Record symptom', exact: true })
    await expect(sheet).toBeVisible()
    await sheet.getByLabel('Body region', { exact: true }).selectOption('SHOULDER_LEFT')
    await sheet.getByLabel('Severity', { exact: true }).fill('4')
    await sheet.getByLabel('Description').fill(description)
    await sheet.getByLabel('Issue', { exact: true }).selectOption('new')
    await sheet.getByLabel('New issue title').fill(title)
    await sheet.getByRole('button', { name: 'Save symptom', exact: true }).click()

    // Then: the sheet closes without navigation, and pending work is visible before draining.
    await expect(sheet).toBeHidden()
    await expect(page).toHaveURL(sessionUrl)
    await expect(page.getByText(/changes? saved on this device/)).toBeVisible()

    await context.setOffline(false)
    await expect(page.getByText(/changes? saved on this device/)).toBeHidden({
      timeout: 75_000,
    })

    const login = await page.request.post(`${API_BASE_URL}/auth/login`, {
      data: { email: EMAIL, password: PASSWORD },
    })
    expect(login.ok()).toBe(true)
    const auth = (await login.json()) as components['schemas']['TokenPairResponse']
    if (auth.accessToken == null) throw new Error('Missing access token')
    const headers = { Authorization: `Bearer ${auth.accessToken}` }

    const response = await page.request.get(`${API_BASE_URL}/workout-sessions/${sessionId}`, {
      headers,
    })
    expect(response.ok()).toBe(true)
    const session = (await response.json()) as components['schemas']['WorkoutSessionResponse']
    expect(session.id).toBe(sessionId)

    const changes = await readSymptoms(page.request, auth.accessToken)
    const issue = changes.find(
      (change) => change.entityType === 'SYMPTOM_ISSUE' && change.title === title,
    ) as Issue | undefined
    const entry = changes.find(
      (change) => change.entityType === 'SYMPTOM_ENTRY' && change.description === description,
    ) as Entry | undefined

    expect(issue?.id).toBeDefined()
    expect(entry?.id).toBeDefined()
    expect(entry?.issueId).toBe(issue?.id)
    expect(entry?.relatedSessionId).toBe(sessionId)
    expect(entry?.customExerciseName).toBe(exerciseName)
    expect(entry?.relatedExerciseId == null).toBe(true)
    expect(entry?.occurredOn).toBe(session.performedOn)
  } finally {
    await context.close()
  }
})
