/** An authorization request id: 16 random bytes as unpadded base64url. */
export const CONSENT_ID = /^[A-Za-z0-9_-]{22}$/

export function isConsentId(value: string | null | undefined): value is string {
  return value != null && CONSENT_ID.test(value)
}

export function consentPath(id: string): string {
  return `/oauth/consent?request=${id}`
}

/** The login path that returns to a consent request; a malformed id is dropped, never carried. */
export function loginPathFor(id: string | null | undefined): string {
  return isConsentId(id) ? `/login?consent=${id}` : '/login'
}

/** Full navigation off the app (the callback is an external URL); a module function so tests can mock it. */
export function leaveTo(url: string): void {
  window.location.assign(url)
}
