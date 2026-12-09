const BEARER = /^bearer +(rpr_(?:live|oat)_[A-Za-z0-9_-]+)$/i
const LABEL_CHARS = 8

export function bearerToken(header: string | null): string | undefined {
  if (header == null) return undefined
  return BEARER.exec(header.trim())?.[1]
}

/** Compared by hostname only: Caddy terminates TLS, so a port in `Host` says nothing about who is calling. */
export function hostAllowed(requestUrl: URL, publicUrl: URL): boolean {
  return requestUrl.hostname === publicUrl.hostname
}

/** Server-to-server callers send no `Origin`; a browser page must be this site's own. */
export function originAllowed(origin: string | null, publicUrl: URL): boolean {
  if (origin == null) return true
  try {
    return new URL(origin).origin === publicUrl.origin
  } catch {
    return false
  }
}

export function isJsonContentType(header: string | null): boolean {
  if (header == null) return false
  return header.split(';')[0]?.trim().toLowerCase() === 'application/json'
}

export function plain(status: number, text: string, headers: Record<string, string> = {}): Response {
  return new Response(text, { status, headers: { 'content-type': 'text/plain; charset=utf-8', ...headers } })
}

export function challenge(metadataUrl: string, invalid = false): Response {
  const error = invalid ? 'error="invalid_token", ' : ''
  return plain(401, 'Authentication required: sign in to Reprise, or send Authorization: Bearer <Reprise API token>.', {
    'www-authenticate': `Bearer ${error}resource_metadata="${metadataUrl}"`,
  })
}

/** The kind prefix (`rpr_live_` or `rpr_oat_`) plus 8 characters: the only part of a token that may be logged. */
export function tokenLabel(token: string): string {
  const kind = /^rpr_[a-z]+_/.exec(token)?.[0] ?? ''
  return token.slice(0, kind.length + LABEL_CHARS)
}
