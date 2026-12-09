import { expect, test } from '@playwright/test'
import { seedUser, signIn } from './helpers'

test('should_staySignedInAfterARefusalAndUseTheNewPassword_when_changingPassword', async ({ page, browser }) => {
  test.setTimeout(240_000)

  // given: a unique account, so changing its password cannot break another journey or a retry
  const user = await seedUser()
  const password = `changed-${crypto.randomUUID()}`
  await signIn(page, user)
  await page.goto('/settings/password')

  // when: the current password is wrong
  await page.getByLabel('Current password', { exact: true }).fill('wrong-current-password')
  await page.getByLabel('New password', { exact: true }).fill(password)
  await page.getByRole('button', { name: 'Change password', exact: true }).click()

  // then: the refusal leaves the authenticated settings navigation usable
  await expect(page.getByRole('alert')).toHaveText('Current password is not right')
  await expect(page).toHaveURL('/settings/password')
  await page.getByRole('navigation').getByRole('link', { name: 'Settings', exact: true }).click()
  await expect(page.getByRole('heading', { name: 'Settings', exact: true })).toBeVisible()
  await expect(page.getByText(user.email, { exact: true })).toBeVisible()
  await page.getByRole('link', { name: 'Change password', exact: true }).click()

  // when: the right current password is supplied
  await page.getByLabel('Current password', { exact: true }).fill(user.password)
  await page.getByLabel('New password', { exact: true }).fill(password)
  await page.getByRole('button', { name: 'Change password', exact: true }).click()

  // then: this device stays signed in and a fresh browser can sign in with the new password
  await expect(page.getByRole('status')).toHaveText('Password changed. Other devices will need to sign in again.')
  await page.getByRole('link', { name: 'Back to Settings', exact: true }).click()
  await expect(page.getByText(user.email, { exact: true })).toBeVisible()
  const otherContext = await browser.newContext()
  try {
    const other = await otherContext.newPage()
    await signIn(other, { email: user.email, password })
    await other.goto('/settings')
    await expect(other.getByText(user.email, { exact: true })).toBeVisible()
  } finally {
    await otherContext.close()
  }
})
