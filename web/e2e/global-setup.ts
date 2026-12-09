import {
  API_BASE_URL, DISPLAY_NAME, EMAIL, INVITE_CODE, PASSWORD, SECOND_DISPLAY_NAME, SECOND_EMAIL,
  SECOND_PASSWORD,
} from './credentials'

function postJson(path: string, body: Record<string, string | number>, token?: string): Promise<Response> {
  return fetch(`${API_BASE_URL}${path}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}) },
    body: JSON.stringify(body),
  })
}

/**
 * Seeds the account the journey signs in as by driving the real `/auth/register` endpoint (C5) —
 * never by writing the row to the database directly, because the registration path is part of what
 * the journey proves.
 *
 * A re-run must be idempotent, and that is harder than it looks here: `AuthService` answers "this
 * invite code is bad" and "this email is already registered" with the identical 401 and the
 * identical detail (`InviteService.REFUSAL`) on purpose, so that holding one open invite cannot be
 * used to enumerate accounts. A failed register therefore does not, by itself, mean the account
 * already exists — it could just as easily mean `E2E_INVITE_CODE` disagrees with the API's
 * `BOOTSTRAP_INVITE_CODE`. The only way to tell those apart is to try signing in with the same
 * credentials: if that succeeds, the account is already there and this run is a no-op; if it also
 * fails, the setup genuinely could not seed the account and must say so loudly rather than let the
 * suite fail later at a `getByRole('heading', { name: 'Today' })` with no explanation.
 */
export default async function globalSetup(): Promise<void> {
  await seedFirstAccount()
  await seedSecondAccount()
}

async function seedFirstAccount(): Promise<void> {
  const registerResponse = await postJson('/auth/register', {
    email: EMAIL,
    password: PASSWORD,
    displayName: DISPLAY_NAME,
    inviteCode: INVITE_CODE,
  })
  if (registerResponse.ok) return

  const loginResponse = await postJson('/auth/login', { email: EMAIL, password: PASSWORD })
  if (loginResponse.ok) return

  const registerDetail = await registerResponse.text()
  throw new Error(
    `Could not seed the e2e account at ${API_BASE_URL}: registration failed ` +
      `(${registerResponse.status} ${registerDetail}) and signing in with the same credentials ` +
      `also failed (${loginResponse.status}). Is the API running, and does E2E_INVITE_CODE match ` +
      'the API\'s BOOTSTRAP_INVITE_CODE?',
  )
}

/**
 * Seeds the second account through an invite the first account issues — the first account is the
 * bootstrap administrator, and the bootstrap code is spent once it exists. Signing in first keeps a
 * re-run idempotent, for the reason given above.
 */
async function seedSecondAccount(): Promise<void> {
  const existing = await postJson('/auth/login', { email: SECOND_EMAIL, password: SECOND_PASSWORD })
  if (existing.ok) return

  const admin = await postJson('/auth/login', { email: EMAIL, password: PASSWORD })
  if (!admin.ok) {
    throw new Error(
      `Could not seed the second e2e account at ${API_BASE_URL}: neither account could sign in ` +
        `(second ${existing.status}, first ${admin.status} ${await admin.text()}).`,
    )
  }
  const { accessToken } = (await admin.json()) as { accessToken: string }
  const invite = await postJson('/invites', { email: SECOND_EMAIL, expiresInDays: 1 }, accessToken)
  if (!invite.ok) {
    throw new Error(
      `Could not seed the second e2e account at ${API_BASE_URL}: the first account could not issue ` +
        `an invite (${invite.status} ${await invite.text()}). Is ${EMAIL} the bootstrap administrator ` +
        'of this database?',
    )
  }
  const { code } = (await invite.json()) as { code: string }
  const register = await postJson('/auth/register', {
    email: SECOND_EMAIL,
    password: SECOND_PASSWORD,
    displayName: SECOND_DISPLAY_NAME,
    inviteCode: code,
  })
  if (!register.ok) {
    throw new Error(
      `Could not seed the second e2e account at ${API_BASE_URL}: registration with a fresh invite ` +
        `failed (${register.status} ${await register.text()}).`,
    )
  }
}
