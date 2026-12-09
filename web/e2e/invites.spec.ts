import { expect, test } from '@playwright/test'
import { PASSWORD } from './credentials'
import { signIn } from './helpers'

test('should_registerThroughAnInviteLink_when_theAdministratorInvitesSomeone', async ({ browser, page }) => {
  test.setTimeout(240_000)
  const email = `e2e-invite-${crypto.randomUUID()}@example.com`

  // given: the bootstrap administrator that global setup uses to invite the second account
  // Capture the native share handoff: desktop Chromium does not provide navigator.share.
  await page.addInitScript(() => {
    Object.defineProperty(navigator, 'share', { configurable: true, value: (data: ShareData) => {
      Object.assign(window, { sharedInvite: data.url })
      return Promise.resolve()
    } })
  })
  await signIn(page)
  await page.goto('/settings/invites')
  await expect(page.getByRole('heading', { name: 'Invites', exact: true })).toBeVisible()

  // when: the administrator creates and shares an invite restricted to a unique email
  await page.getByLabel('Email (optional)', { exact: true }).fill(email)
  await page.getByRole('group', { name: 'Expires in', exact: true })
    .getByRole('button', { name: '1 day', exact: true }).click()
  await page.getByRole('button', { name: 'Create invite', exact: true }).click()
  const codeBox = page.getByRole('status').filter({ hasText: 'Shown only now.' })
  await expect(codeBox.getByText('Invite code', { exact: true })).toBeVisible()
  await expect(codeBox).toContainText(`For ${email}`)
  await codeBox.getByRole('button', { name: 'Share link', exact: true }).click()
  await expect.poll(() => page.evaluate(() => (window as Window & { sharedInvite?: string }).sharedInvite)).toBeTruthy()
  const link = await page.evaluate(() => (window as Window & { sharedInvite?: string }).sharedInvite)
  if (link === undefined) throw new Error('Share did not hand off an invite link')
  const url = new URL(link)
  expect(url.pathname).toBe('/register')
  expect(url.search).toBe('')
  const code = new URLSearchParams(url.hash.slice(1)).get('code')
  expect(code).toMatch(/^rpi_/)
  await expect(codeBox.getByText(code!, { exact: true })).toBeVisible()

  // then: a signed-out browser receives the code from the fragment and registers through the form
  const recipientContext = await browser.newContext()
  try {
    const recipient = await recipientContext.newPage()
    await recipient.goto(link)
    await expect(recipient.getByRole('heading', { name: 'Create account', exact: true })).toBeVisible()
    await expect(recipient.getByLabel('Invite code', { exact: true })).toHaveValue(code!)
    await recipient.getByLabel('Display name', { exact: true }).fill('Invited Runner')
    await recipient.getByLabel('Email', { exact: true }).fill(email)
    await recipient.getByLabel('Password', { exact: true }).fill(PASSWORD)
    await recipient.getByRole('button', { name: 'Create account', exact: true }).click()
    await expect(recipient).toHaveURL('/welcome')
    await recipient.getByRole('button', { name: 'Skip', exact: true }).click()
    await expect(recipient.getByRole('heading', { name: 'Today', exact: true })).toBeVisible()
    await recipient.goto('/settings')
    await expect(recipient.getByText(email, { exact: true })).toBeVisible()
  } finally {
    await recipientContext.close()
  }
})
