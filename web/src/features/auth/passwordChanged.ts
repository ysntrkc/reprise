const PASSWORD_CHANGED_KEY = 'reprise.passwordChanged'
let inMemoryPasswordChanged = false

export function markPasswordChanged(): void {
  inMemoryPasswordChanged = true
  try {
    sessionStorage.setItem(PASSWORD_CHANGED_KEY, 'true')
  } catch {
    // Private browsing can reject storage access. The reset itself is still complete.
  }
}

export function peekPasswordChanged(): boolean {
  if (inMemoryPasswordChanged) return true
  try {
    return sessionStorage.getItem(PASSWORD_CHANGED_KEY) === 'true'
  } catch {
    return false
  }
}

export function clearPasswordChanged(): void {
  inMemoryPasswordChanged = false
  try {
    sessionStorage.removeItem(PASSWORD_CHANGED_KEY)
  } catch {
    // Private browsing can reject storage access.
  }
}
