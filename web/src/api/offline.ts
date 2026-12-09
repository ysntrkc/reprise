/**
 * The device has no connection, and this call has nowhere to go. Distinct from a server refusal:
 * nothing was sent, so nothing can have half-happened, and a retry is the whole remedy.
 *
 * It lives beside the client rather than inside one feature because every server-only path needs
 * it — a second class of the same name elsewhere would make `instanceof` silently miss one of them.
 * The message is the caller's, since a user who tried to export must not be told about exercises.
 */
export class OfflineError extends Error {
  constructor(message: string) {
    super(message)
    this.name = 'OfflineError'
  }
}

/** Throws before a doomed request reaches `fetch`, whose own failure reads "Failed to fetch". */
export function requireOnline(message: string): void {
  if (!navigator.onLine) throw new OfflineError(message)
}
