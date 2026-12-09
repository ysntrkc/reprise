import { useLiveQuery } from 'dexie-react-hooks'
import { db } from '../../../db/schema'
import { toHistory, type HistoryView } from '../history'

/**
 * Every mirrored session, parsed and ordered, with a count of any row that could not be read.
 *
 * The projection and the ordering live in `history.ts` so they are testable without a database or
 * a render — the split `searchExercises` established. This hook is only the subscription.
 */
export function useSessionHistory(): HistoryView | undefined {
  return useLiveQuery(async () => toHistory(await db.workoutSessions.toArray()), [])
}
