import { expect, test } from '@playwright/test'
import { SECOND_EMAIL, SECOND_PASSWORD } from './credentials'
import { signIn } from './helpers'

test('should_addASharedRoutineThroughALink_when_anotherPersonOpensItSignedOut', async ({ browser }) => {
  // Two sign-ins and up to one full sync poll (75s) exceed the default 120s budget.
  test.setTimeout(240_000)
  // Unique per run: both accounts are reused across runs, and a fixed name would match every
  // earlier run's routine and copy on Train.
  const routineName = `Shared Push ${crypto.randomUUID().slice(0, 8)}`

  // given: A has a routine that has reached the server
  const sharerContext = await browser.newContext()
  const sharer = await sharerContext.newPage()
  await signIn(sharer)
  await sharer.getByRole('link', { name: '+ New routine', exact: true }).click()
  await sharer.getByLabel('Name').fill(routineName)
  await sharer.getByRole('button', { name: '+ Add exercise', exact: true }).click()
  const picker = sharer.getByRole('dialog', { name: 'Add exercise', exact: true })
  await picker.getByRole('searchbox', { name: 'Search exercises' }).fill('Barbell Squat')
  // `.first()` and the timeout for the reasons in offline-session.spec.ts: any squat will do, and
  // the catalogue mirror may still be landing right after sign-in.
  await picker.getByRole('button', { name: 'Barbell Squat' }).first().click({ timeout: 15_000 })
  await sharer.getByRole('button', { name: 'Save' }).click()
  await expect(sharer.getByText(routineName)).toBeVisible()
  // A link shares the server's copy, so the create must have left the outbox first; 75s covers one
  // full sync poll, as in offline-session.spec.ts.
  await expect(sharer.getByText(/change saved on this device/)).toBeHidden({ timeout: 75_000 })

  // when: A creates a reusable seven-day link from the editor
  await sharer.getByRole('button', { name: routineName }).click()
  await sharer.getByRole('dialog', { name: `Start ${routineName}` }).getByRole('link', { name: 'Edit', exact: true }).click()
  await sharer.getByRole('button', { name: 'More' }).click()
  await sharer.getByRole('button', { name: 'Share', exact: true }).click()
  const sheet = sharer.getByRole('dialog', { name: `Share ${routineName}` })
  await sheet.getByRole('button', { name: 'Create a link' }).click()
  await sheet.getByRole('button', { name: 'Anyone with the link' }).click()
  await sheet.getByRole('button', { name: '7 days' }).click()
  await sheet.getByRole('button', { name: 'Create link' }).click()
  const link = (await sheet.getByText(/\/share\/[A-Za-z0-9_-]{43}$/).textContent())!.trim()

  // and: B, signed out in another browser, opens it
  const recipientContext = await browser.newContext()
  const recipient = await recipientContext.newPage()
  await recipient.goto(link)

  // then: B signs in first (R9) and comes back to the link
  await expect(recipient).toHaveURL(/\/login\?share=[A-Za-z0-9_-]{43}$/)
  await recipient.getByLabel('Email').fill(SECOND_EMAIL)
  await recipient.getByLabel('Password', { exact: true }).fill(SECOND_PASSWORD)
  await recipient.getByRole('button', { name: 'Sign in' }).click()
  await expect(recipient).toHaveURL(/\/share\/[A-Za-z0-9_-]{43}$/)
  await expect(recipient.getByRole('heading', { name: routineName })).toBeVisible()

  // when: B adds it
  await recipient.getByRole('button', { name: 'Add to my routines' }).click()

  // then: B's own copy opens in the editor, and Train lists it
  await expect(recipient).toHaveURL(/\/routines\/[0-9a-f-]{36}$/)
  await expect(recipient.getByLabel('Name')).toHaveValue(routineName)
  await recipient.goto('/routines')
  await expect(recipient.getByText(routineName)).toBeVisible()

  await sharerContext.close()
  await recipientContext.close()
})
