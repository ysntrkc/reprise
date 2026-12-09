import { useEffect } from 'react'

export type StorageStatus = 'persisted' | 'not-persisted' | 'unsupported'

/** The browser's current answer, without asking for anything. */
export async function readStorageStatus(): Promise<StorageStatus> {
  const storage = typeof navigator === 'undefined' ? undefined : navigator.storage
  if (!storage?.persisted) return 'unsupported'
  try {
    return (await storage.persisted()) ? 'persisted' : 'not-persisted'
  } catch {
    // A rejected read promises nothing, the same as a refusal.
    return 'not-persisted'
  }
}

/**
 * Asks the browser to keep the offline copy, unless it already does. Safari evicts a site's data
 * after seven idle days, and the mirror holds sets that may not have synced yet. Never throws: a
 * refused or failing request leaves the app exactly as it was.
 */
export async function ensurePersistentStorage(): Promise<StorageStatus> {
  if (typeof navigator === 'undefined' || !navigator.storage?.persist) return 'unsupported'
  const status = await readStorageStatus()
  if (status !== 'not-persisted') return status
  try {
    return (await navigator.storage.persist()) ? 'persisted' : 'not-persisted'
  } catch {
    return 'not-persisted'
  }
}

/** Once per launch, once someone is signed in; the request is idempotent if they sign in again. */
export function usePersistentStorage(signedIn: boolean): void {
  useEffect(() => {
    if (signedIn) void ensurePersistentStorage()
  }, [signedIn])
}
