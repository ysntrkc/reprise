/**
 * The one definition of who the E2E run signs in as.
 *
 * Both the global setup, which seeds the account through the real registration endpoint, and the
 * journey, which types the same credentials into the login form, read from here. They held separate
 * copies before, and the copies were free to disagree — which is exactly how the password default
 * stayed at an eight-character value the API had always refused.
 *
 * `PASSWORD` must be at least twelve characters: `RegisterRequest.password` carries
 * `@Size(min = 12, max = 200)`, so a shorter one earns a 400 at registration and the run fails
 * before the first assertion. There is no complexity rule, only the length.
 */
export const API_BASE_URL = process.env.E2E_API_BASE_URL ?? 'http://localhost:8080/api/v1'
export const EMAIL = process.env.E2E_EMAIL ?? 'e2e@example.com'
export const PASSWORD = process.env.E2E_PASSWORD ?? 'e2e-password-1234'
export const DISPLAY_NAME = process.env.E2E_DISPLAY_NAME ?? 'E2E Runner'
export const INVITE_CODE =
  process.env.E2E_INVITE_CODE ?? process.env.BOOTSTRAP_INVITE_CODE ?? 'dev-bootstrap'

/**
 * The second account, for journeys between two people. It is invited by the first account, which is
 * the bootstrap administrator on a fresh database, so it needs no invite code of its own.
 */
export const SECOND_EMAIL = process.env.E2E_SECOND_EMAIL ?? 'e2e-second@example.com'
export const SECOND_PASSWORD = process.env.E2E_SECOND_PASSWORD ?? 'e2e-password-5678'
export const SECOND_DISPLAY_NAME = process.env.E2E_SECOND_DISPLAY_NAME ?? 'E2E Second'
