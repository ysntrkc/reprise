import { expect, test, type Page } from '@playwright/test'
import { finishStartingSession, signIn } from './helpers'

// The iPhone's home indicator strip. WebKit cannot emulate `env(safe-area-inset-*)`, so the non-zero
// case runs on Chromium through CDP, which checks this CSS's arithmetic with a real inset; WebKit's
// own inset delivery stays a hardware residual (spec 2026-10-17 R7).
const HOME_INDICATOR = 34

async function setBottomInset(page: Page, bottom: number): Promise<void> {
  const cdp = await page.context().newCDPSession(page)
  await cdp.send('Emulation.setSafeAreaInsetsOverride', { insets: { top: 0, left: 0, right: 0, bottom } })
  // The override is only worth testing against if the build honours it, so prove that first.
  const probed = await page.evaluate(() => {
    const probe = document.createElement('div')
    probe.style.paddingBottom = 'env(safe-area-inset-bottom)'
    document.body.append(probe)
    const value = getComputedStyle(probe).paddingBottom
    probe.remove()
    return value
  })
  expect(probed, 'this Chromium build must honour Emulation.setSafeAreaInsetsOverride').toBe(`${bottom}px`)
}

/** Every tab sits above the inset, and the end of a scrolled page clears the bar. */
async function expectTabBarClearsTheInset(page: Page, inset: number): Promise<void> {
  const innerHeight = await page.evaluate(() => window.innerHeight)
  const nav = page.getByRole('navigation')
  for (const link of await nav.getByRole('link').all()) {
    const box = await link.boundingBox()
    expect(box, 'tab link has a box').not.toBeNull()
    expect(box!.y + box!.height).toBeLessThanOrEqual(innerHeight - inset + 0.5)
  }

  await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight))
  const navTop = (await nav.boundingBox())!.y
  const last = page.locator(':is(a, button, input, select, textarea):not(nav *)').last()
  const lastBox = await last.boundingBox()
  expect(lastBox, 'the page has a last control').not.toBeNull()
  expect(lastBox!.y + lastBox!.height, 'the last control on a scrolled page is not under the tab bar')
    .toBeLessThanOrEqual(navTop + 0.5)
}

test('should_keepTheTabBarAboveTheHomeIndicator_when_theBottomInsetIs34px', async ({ page }, testInfo) => {
  test.skip(testInfo.project.name !== 'chromium', 'CDP inset emulation is Chromium only')
  await signIn(page)
  await setBottomInset(page, HOME_INDICATOR)

  await expectTabBarClearsTheInset(page, HOME_INDICATOR)
  await page.getByRole('link', { name: 'Settings' }).click()
  await expect(page.getByRole('heading', { name: 'Settings', exact: true })).toBeVisible()
  await expectTabBarClearsTheInset(page, HOME_INDICATOR)
})

test('should_keepTheTabBarClear_when_thereIsNoInset', async ({ page }) => {
  await signIn(page)
  await expectTabBarClearsTheInset(page, 0)
  await page.getByRole('link', { name: 'Settings' }).click()
  await expect(page.getByRole('heading', { name: 'Settings', exact: true })).toBeVisible()
  await expectTabBarClearsTheInset(page, 0)

  // Without `viewport-fit=cover`, iOS letterboxes the page and reports every inset as zero, so the
  // padding above would never meet a real home indicator.
  expect(await page.locator('meta[name="viewport"]').getAttribute('content')).toContain('viewport-fit=cover')
})

test('should_keepTheSessionFooterAboveTheInset_when_logging', async ({ page }, testInfo) => {
  test.skip(testInfo.project.name !== 'chromium', 'CDP inset emulation is Chromium only')
  await signIn(page)
  await setBottomInset(page, HOME_INDICATOR)

  const name = `Layout Probe ${crypto.randomUUID().slice(0, 8)}`
  await page.getByRole('button', { name: 'Empty session', exact: true }).click()
  await page.getByRole('dialog', { name: 'Start session', exact: true })
    .getByRole('button', { name: 'Start session', exact: true }).click()
  await finishStartingSession(page)
  await page.getByRole('button', { name: 'Add exercise', exact: true }).click()
  const picker = page.getByRole('dialog', { name: 'Add exercise', exact: true })
  await picker.getByRole('searchbox', { name: 'Search exercises' }).fill(name)
  await picker.getByRole('button', { name: `Add “${name}” by name` }).click()
  await page.getByRole('button', { name: 'Add set', exact: true }).click()

  const primary = page.getByRole('button', { name: /^(Log set \d+|Start hold, set \d+)$/ })
  await expect(primary).toBeVisible()
  const innerHeight = await page.evaluate(() => window.innerHeight)
  const box = (await primary.boundingBox())!
  expect(box.y + box.height, 'the logging button sits above the home indicator')
    .toBeLessThanOrEqual(innerHeight - HOME_INDICATOR + 0.5)
})

// R8: the inline button (sub-project 48 R11) must stay reachable when the software keyboard leaves
// little room. A layout-viewport resize is not iOS's visual-viewport keyboard; this is a
// constrained-height regression check, not keyboard certification.
const KEYBOARD_LEFT = { width: 393, height: 659 - 336 }
const AUTH_FORMS = [
  { path: '/login', field: 'Password', button: 'Sign in' },
  { path: '/register', field: 'Password', button: 'Create account' },
  { path: '/forgot-password', field: 'Email', button: 'Send reset link' },
  // A made-up token renders the form; it is never submitted.
  { path: '/reset-password?token=e2e-layout-probe', field: 'New password', button: 'Set new password' },
]

for (const form of AUTH_FORMS) {
  test(`should_reachTheSubmitButton_when_aKeyboardLeaves323px_on_${form.path.split('?')[0]}`, async ({ page }, testInfo) => {
    test.skip(testInfo.project.name !== 'webkit-iphone', 'the iPhone profile only')
    await page.goto(form.path)
    await page.setViewportSize(KEYBOARD_LEFT)

    const field = page.getByLabel(form.field, { exact: true })
    await field.focus()
    const button = page.getByRole('button', { name: form.button, exact: true })
    await button.scrollIntoViewIfNeeded()

    const box = (await button.boundingBox())!
    expect(box.y).toBeGreaterThanOrEqual(-0.5)
    expect(box.y + box.height).toBeLessThanOrEqual(KEYBOARD_LEFT.height + 0.5)
    const hit = await page.evaluate(({ x, y }) => {
      const element = document.elementFromPoint(x, y)
      return element?.closest('button')?.textContent?.trim() ?? null
    }, { x: box.x + box.width / 2, y: box.y + box.height / 2 })
    expect(hit, 'nothing covers the button').toBe(form.button)
    expect(await field.evaluate((element) => element === document.activeElement)).toBe(true)
  })
}
