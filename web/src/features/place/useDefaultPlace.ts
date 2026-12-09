import { useLiveQuery } from 'dexie-react-hooks'
import { db } from '../../db/schema'
import { safeParseMirroredSession } from '../session/mirror'
import type { SessionDraft } from '../session/types'
import { defaultPlaceId } from './defaultPlace'
import { usePlaces } from './usePlaces'

/**
 * `defaultPlaceId` over the mirror. `undefined` until both live queries have answered, so a
 * caller never acts on an empty first emission and mistakes it for "no places".
 */
export function useDefaultPlaceId(): string | null | undefined {
  const places = usePlaces()
  const sessions = useLiveQuery(async () => (await db.workoutSessions.toArray()).flatMap((row): SessionDraft[] => {
    const draft = row.deletedAt == null ? safeParseMirroredSession(row.data) : null
    return draft === null ? [] : [draft]
  }), [])
  return places === undefined || sessions === undefined ? undefined : defaultPlaceId(places, sessions)
}
