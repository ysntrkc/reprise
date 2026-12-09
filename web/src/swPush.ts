/**
 * The push handlers' decisions, kept free of service-worker globals so they can be unit-tested the
 * way `swNavigation.ts` is. `sw.ts` only wires them to the events.
 */
export type PushDisplay = { title: string; body: string; url: string }

const DEFAULT_URL = '/routines'

const DEFAULTS: PushDisplay = {
  title: 'Time to train',
  body: 'Open Reprise to start your next session',
  url: DEFAULT_URL,
}

function textOr(value: unknown, fallback: string): string {
  return typeof value === 'string' && value.trim() !== '' ? value : fallback
}

/** A payload that is missing, malformed or partly empty still shows a notification. */
export function parsePushPayload(data: string | null): PushDisplay {
  if (data === null) return DEFAULTS
  let parsed: unknown
  try {
    parsed = JSON.parse(data)
  } catch {
    return DEFAULTS
  }
  if (typeof parsed !== 'object' || parsed === null) return DEFAULTS
  const fields = parsed as Record<string, unknown>
  return {
    title: textOr(fields.title, DEFAULTS.title),
    body: textOr(fields.body, DEFAULTS.body),
    url: textOr(fields.url, DEFAULTS.url),
  }
}

/**
 * Where a tap on the notification goes. Only this app's own origin is followed: the payload comes
 * from a server, and a notification must never become a link to somewhere else.
 */
export function targetUrl(url: string, origin: string): string {
  try {
    const resolved = new URL(url, origin)
    if (resolved.origin === origin) return resolved.href
  } catch {
    // an unparseable url falls through to the default
  }
  return new URL(DEFAULT_URL, origin).href
}

/** An open app keeps its current screen and any unsaved input. */
export function notificationClickAction<T extends { url: string }>(windows: readonly T[], url: string, origin: string):
  { type: 'focus'; client: T } | { type: 'open'; url: string } {
  const client = windows.find((window) => new URL(window.url).origin === origin)
  return client === undefined ? { type: 'open', url: targetUrl(url, origin) } : { type: 'focus', client }
}
