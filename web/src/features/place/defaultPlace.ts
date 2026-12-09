import type { SessionDraft } from '../session/types'
import type { Place } from './types'

/** When the session began; a session never started has only its day, which sorts before any time on it. */
const startKey = (session: SessionDraft): string => session.startedAt ?? session.performedOn

/**
 * Where a new routine or an empty session most likely belongs: the place of the newest session
 * while that place is still active, otherwise the first active place. `places` is expected in
 * display order and `sessions` free of deleted rows. A mirrored row can lack `placeId`, so it is
 * checked with `== null`.
 */
export function defaultPlaceId(places: readonly Place[], sessions: readonly SessionDraft[]): string | null {
  const active = places.filter((place) => !place.archived)
  const newest = sessions.reduce<SessionDraft | undefined>(
    (best, session) => (best === undefined || startKey(session) > startKey(best) ? session : best),
    undefined,
  )
  const lastUsed = newest?.placeId == null ? undefined : active.find((place) => place.id === newest.placeId)
  return lastUsed?.id ?? active[0]?.id ?? null
}
