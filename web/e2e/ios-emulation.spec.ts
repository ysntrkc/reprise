import { expect, test } from '@playwright/test'

// The journeys build their own contexts with `browser.newContext()`. Playwright's runner fills the
// project's `use` options into those (spec 2026-10-17 §3), and this pins it: if a journey's context
// silently fell back to a desktop default, every WebKit result would be about the wrong device.
test('should_emulateAnIphone_when_runOnTheWebkitProject', async ({ browser }, testInfo) => {
  test.skip(testInfo.project.name !== 'webkit-iphone', 'iPhone emulation is the webkit-iphone project only')

  const context = await browser.newContext()
  const page = await context.newPage()
  await page.goto('/login')

  expect(await page.evaluate(() => navigator.userAgent)).toContain('iPhone')
  expect(await page.evaluate(() => [window.innerWidth, window.innerHeight])).toEqual([393, 659])
  expect(await page.evaluate(() => 'ontouchstart' in window)).toBe(true)
  await context.close()
})
