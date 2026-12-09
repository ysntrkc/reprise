import { Navigate, useParams, useSearchParams } from 'react-router'
import { isShareToken, loginPathForShare, sharePath } from '../share/shareLink'
import { consentPath, isConsentId, loginPathFor } from './consentLink'

/** Signed out at the consent URL: sign in first, carrying the request id (if it is one) along. */
export function SignedOutConsent() {
  const [params] = useSearchParams()
  return <Navigate to={loginPathFor(params.get('request'))} replace />
}

/** Signed out at a share link: sign in first, carrying the token along (plan R9). */
export function SignedOutShare() {
  const { token } = useParams<{ token: string }>()
  return <Navigate to={loginPathForShare(token)} replace />
}

/** Signed in at `/login?consent=<id>` or `/login?share=<token>`: back to that destination, else the app's start. */
export function LoginReturn() {
  const [params] = useSearchParams()
  const id = params.get('consent')
  const share = params.get('share')
  if (isConsentId(id)) return <Navigate to={consentPath(id)} replace />
  return <Navigate to={isShareToken(share) ? sharePath(share) : '/routines'} replace />
}
