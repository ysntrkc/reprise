import { expect, test } from '@playwright/test'
import { API_BASE_URL } from './credentials'
import { seedUser, signIn } from './helpers'

test('should_showRestWarmupRecordsAndSummary_when_loggingAnEmptySession', async ({ page, request }) => {
  test.setTimeout(240_000)

  // given: an isolated account with an earlier working set, pulled through the real change feed
  const user = await seedUser()
  const headers = { Authorization: `Bearer ${user.accessToken}` }
  const search = await request.get(`${API_BASE_URL}/exercises?q=deadlift&limit=1`, { headers })
  expect(search.ok()).toBe(true)
  const [exercise] = ((await search.json()) as { items: { id: string; name: string }[] }).items
  if (exercise === undefined) throw new Error('the catalogue holds no deadlift')
  const earlier = new Date(Date.now() - 86_400_000).toISOString()
  const seeded = await request.post(`${API_BASE_URL}/workout-sessions`, {
    headers,
    data: {
      performedOn: earlier.slice(0, 10), status: 'COMPLETED', startedAt: earlier, completedAt: earlier,
      exercises: [{ exerciseId: exercise.id, orderIndex: 0, sets: [
        { setIndex: 0, setType: 'WORKING', reps: 5, weightKg: 80, completed: true },
      ] }],
    },
  })
  expect(seeded.ok()).toBe(true)
  await signIn(page, user)

  // when: a quick-start session gets two sets and the first one is logged
  await page.getByRole('button', { name: 'Empty session', exact: true }).click()
  await page.getByRole('dialog', { name: 'Start session', exact: true })
    .getByRole('button', { name: 'Start session', exact: true }).click()
  await expect(page).toHaveURL(/\/sessions\/[0-9a-f-]{36}$/)
  await page.getByRole('button', { name: 'Add exercise', exact: true }).click()
  const picker = page.getByRole('dialog', { name: 'Add exercise', exact: true })
  await picker.getByRole('searchbox', { name: 'Search exercises' }).fill(exercise.name)
  await picker.getByRole('button').filter({ has: page.getByText(exercise.name, { exact: true }) }).first().click({ timeout: 15_000 })
  await page.getByRole('button', { name: 'Add set', exact: true }).click()
  await page.getByRole('button', { name: 'Add set', exact: true }).click()
  const first = page.getByRole('group', { name: 'Set 1', exact: true })
  await first.getByRole('button', { name: /^Weight \(kg\):/ }).click()
  await page.getByRole('dialog').getByLabel('Weight (kg)', { exact: true }).fill('60')
  await page.getByRole('button', { name: 'Use 60 kg', exact: true }).click()
  await first.getByRole('spinbutton', { name: 'Reps', exact: true }).fill('5')
  await page.getByRole('button', { name: 'Log set 1', exact: true }).click()

  // then: rest starts, and the logged set can be tagged as a warm-up through its sheet
  const rest = page.getByRole('progressbar', { name: 'Rest remaining' })
  await expect(rest).toBeVisible()
  await expect.poll(async () => Number(await rest.getAttribute('aria-valuenow'))).toBeGreaterThan(0)
  await page.getByRole('button', { name: 'Skip', exact: true }).click()
  await first.getByRole('button', { name: 'Set 1, working. Change type', exact: true }).click()
  const setSheet = page.getByRole('dialog', { name: 'Set 1', exact: true })
  await setSheet.getByText('Warm-up', { exact: true }).click()
  await expect(setSheet.getByRole('radio', { name: /Warm-up/ })).toBeChecked()
  await setSheet.getByRole('button', { name: 'Done', exact: true }).click()
  await expect(first.getByRole('button', { name: 'Set 1, warm-up. Change type', exact: true })).toHaveText('W')

  // when: the heavier working set beats the earlier session
  const second = page.getByRole('group', { name: 'Set 2', exact: true })
  await second.getByRole('button', { name: /^Weight \(kg\):/ }).click()
  await page.getByRole('dialog').getByLabel('Weight (kg)', { exact: true }).fill('100')
  await page.getByRole('button', { name: 'Use 100 kg', exact: true }).click()
  await second.getByRole('spinbutton', { name: 'Reps', exact: true }).fill('5')
  await page.getByRole('button', { name: 'Log set 2', exact: true }).click()

  // then: the record is visible and announced, and even the final set starts rest
  const record = page.getByRole('status', { name: 'New record', exact: true })
  await expect(record).toHaveAttribute('aria-live', 'polite')
  await expect(record).toContainText(`New best on ${exercise.name}: e1RM 117 kg, up from 93 kg.`)
  await expect(record).toContainText(`New record. ${exercise.name}, estimated one-rep max 117 kilograms, up from 93.`)
  await expect(second.getByRole('img', { name: 'Logged, record', exact: true })).toBeVisible()
  await expect(second.getByText('Record', { exact: true })).toBeVisible()
  await expect(rest).toBeVisible()
  await page.getByRole('button', { name: 'Complete session', exact: true }).click()
  const summary = page.getByRole('dialog', { name: 'Workout', exact: true })
  await expect(summary.getByText('Session complete', { exact: true })).toBeVisible()
  await expect(summary.getByRole('term')).toHaveText(['Time', 'Sets', 'Volume'])
  await expect(summary.getByRole('definition').nth(0)).not.toHaveText('—')
  await expect(summary.getByRole('definition').nth(1)).toHaveText('1')
  await expect(summary.getByRole('definition').nth(2)).toHaveText('0.5 t')
  await expect(summary.getByRole('heading', { name: 'Records', exact: true })).toBeVisible()
  await expect(summary.getByRole('listitem').filter({ hasText: exercise.name })).toContainText('e1RM · was 93 kg')
  await summary.getByRole('button', { name: 'Done', exact: true }).click()
  await expect(summary).toBeHidden()
  await expect(page.getByRole('button', { name: 'Reopen', exact: true })).toBeVisible()
})
