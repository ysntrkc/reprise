import { expect, test } from '@playwright/test'
import { finishStartingSession, signIn, swipe } from './helpers'

test('should_moveBetweenExercisesByTouch_when_swipingInFocus', async ({ browser }, testInfo) => {
  test.skip(testInfo.project.name !== 'webkit-iphone', 'Touch gestures are the webkit-iphone project only')

  const context = await browser.newContext()
  const page = await context.newPage()
  await signIn(page)

  await page.waitForFunction(() => navigator.serviceWorker.controller !== null)

  await page.getByRole('button', { name: 'Empty session' }).click()
  await page.getByRole('button', { name: 'Start session' }).click()
  await finishStartingSession(page)
  await expect(page).toHaveURL(/\/sessions\/[0-9a-f-]+/)

  // Add the first catalogue exercise through the picker
  await page.getByRole('button', { name: 'Add exercise', exact: true }).click()
  const picker = page.getByRole('dialog', { name: 'Add exercise', exact: true })
  await picker.getByRole('searchbox', { name: 'Search exercises' }).fill('Barbell Squat')
  await picker.getByRole('button', { name: 'Barbell Squat' }).first().click({ timeout: 15_000 })
  await expect(page.getByRole('button', { name: '1 of 1' })).toBeVisible()

  // Return to list view to add the second catalogue exercise
  await page.getByRole('button', { name: '1 of 1' }).click()
  await expect(page.getByRole('button', { name: 'Add exercise', exact: true })).toBeVisible()
  await page.getByRole('button', { name: 'Add exercise', exact: true }).click()
  await picker.getByRole('searchbox', { name: 'Search exercises' }).fill('Deadlift')
  await picker.getByRole('button', { name: 'Deadlift' }).first().click({ timeout: 15_000 })
  await expect(page.getByRole('button', { name: '2 of 2' })).toBeVisible()

  // Step back into Focus view on exercise 1
  await page.getByRole('button', { name: 'Previous exercise' }).click()
  await expect(page.getByRole('button', { name: '1 of 2' })).toBeVisible()

  const region = page.getByRole('region', { name: 'Focus exercise' })
  const box = await region.boundingBox()
  expect(box).not.toBeNull()
  const midY = Math.round(box!.y + box!.height / 2)

  // 1. Swipe left (300 -> 100) advances to exercise 2
  await swipe(region, { x: 300, y: midY }, { x: 100, y: midY })
  await expect(page.getByRole('button', { name: '2 of 2' })).toBeVisible()

  // 2. Swipe right (100 -> 300) returns to exercise 1
  await swipe(region, { x: 100, y: midY }, { x: 300, y: midY })
  await expect(page.getByRole('button', { name: '1 of 2' })).toBeVisible()

  // 3. Swipe left again to exercise 2; then swipe right starting at the edge zone (x=10) is ignored
  await swipe(region, { x: 300, y: midY }, { x: 100, y: midY })
  await expect(page.getByRole('button', { name: '2 of 2' })).toBeVisible()
  await swipe(region, { x: 10, y: midY }, { x: 300, y: midY })
  await expect(page.getByRole('button', { name: '2 of 2' })).toBeVisible()

  // 4. Swipe starting on an input inside the card is ignored
  await page.getByRole('button', { name: 'Add set' }).click()
  const input = page.getByLabel('Reps').first()
  await expect(input).toBeVisible()
  const inputRect = await input.boundingBox()
  expect(inputRect).not.toBeNull()
  const inputY = Math.round(inputRect!.y + inputRect!.height / 2)
  await swipe(input, { x: 100, y: inputY }, { x: 300, y: inputY })
  await expect(page.getByRole('button', { name: '2 of 2' })).toBeVisible()

  // 5. Pull down from top opens the List view
  await page.evaluate(() => {
    window.scrollTo(0, 0)
    document.querySelector('[role="region"][aria-label="Focus exercise"]')?.scrollTo(0, 0)
  })
  await swipe(region, { x: 200, y: 150 }, { x: 200, y: 300 })
  await expect(page.getByRole('button', { name: 'Complete session' })).toBeVisible()

  // Clean up: delete the draft session so Today stays clean for later journeys
  await page.getByRole('button', { name: 'Delete session' }).click()
  await page.getByRole('button', { name: 'Confirm delete' }).click()
  await expect(page).toHaveURL(/\/sessions$/)

  await context.close()
})
