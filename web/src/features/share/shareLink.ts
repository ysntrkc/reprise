export const SHARE_TOKEN = /^[A-Za-z0-9_-]{43}$/

export function isShareToken(value: string | null | undefined): value is string {
  return typeof value === 'string' && SHARE_TOKEN.test(value)
}

export function sharePath(token: string): string {
  return `/share/${encodeURIComponent(token)}`
}

export function loginPathForShare(token: string | null | undefined): string {
  return isShareToken(token) ? `/login?share=${encodeURIComponent(token)}` : '/login'
}

export function absoluteShareUrl(url: string): string {
  return new URL(url, window.location.origin).href
}

/** Accept a token or an HTTPS share link copied from any Reprise host. */
export function tokenFromPaste(text: string): string | null {
  const value = text.trim()
  if (isShareToken(value)) return value
  try {
    const url = new URL(value)
    if (url.protocol !== 'https:') return null
    const match = /^\/share\/([A-Za-z0-9_-]{43})$/.exec(url.pathname)
    return match?.[1] ?? null
  } catch {
    return null
  }
}
