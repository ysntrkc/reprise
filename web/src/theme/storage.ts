/**
 * `localStorage` access that cannot throw.
 *
 * In Safari private mode and wherever site data is blocked, `getItem` and `setItem` throw rather
 * than returning null. A preference is never worth a blank screen, so a throw degrades to "the
 * default, not remembered" (spec §3.3).
 */

export function readLocal(key: string): string | null {
  try {
    return localStorage.getItem(key)
  } catch {
    return null
  }
}

/** Returns whether the value was actually stored, so a caller can tell the user if it matters. */
export function writeLocal(key: string, value: string): boolean {
  try {
    localStorage.setItem(key, value)
    return true
  } catch {
    return false
  }
}
