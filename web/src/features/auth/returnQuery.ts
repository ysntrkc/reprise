import { isConsentId } from '../assistants/consentLink'
import { isShareToken } from '../share/shareLink'

/** Returns only a validated, encoded return parameter for the auth flow. */
export function returnQuery(search: string): string {
  const parameters = new URLSearchParams(search)
  const consent = parameters.get('consent')
  if (isConsentId(consent)) return `?consent=${encodeURIComponent(consent)}`

  const share = parameters.get('share')
  return isShareToken(share) ? `?share=${encodeURIComponent(share)}` : ''
}
