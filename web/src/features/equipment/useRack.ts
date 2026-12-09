import { useLiveQuery } from 'dexie-react-hooks'
import { useMemo } from 'react'
import { db } from '../../db/schema'
import { parseExercise } from '../exercise/catalogue'
import { chipsFor, type Chip } from './chips'
import { missingTodayFor } from './corrections'
import { ambiguousKind as findAmbiguousKind, selectEntry } from './kinds'
import { observeLadder, type ExerciseKey, type Observed } from './inference'
import { parseRack, unreadKinds, type RackEntry } from './model'

export type Rack = {
  observed: Observed | null
  observedPerHand: Observed | null
  rack: RackEntry | null
  /** The kind described twice at this place (rack suggestions are off), or null. */
  ambiguousKind: string | null
  chips: Chip[]
}

/** A stable primitive to key memoisation on, since `ExerciseKey` is a fresh object every render. */
function keyOf(key: ExerciseKey): string {
  return 'exerciseId' in key ? `e:${key.exerciseId}` : `c:${key.customName}`
}

/**
 * `rack` alone, with none of the session/observation machinery `useRack` builds on top of it.
 * `useRack` calls this internally, so there stays exactly one parser.
 *
 * Originally split out of `useRack` so `SetRow`'s plate tray — which takes `rack` as a prop because
 * hooks cannot be called conditionally — was not made to also run `useRack`'s
 * `db.workoutSessions.toArray()` live query on every one of a session's `SetRow`s. That query is a
 * full-table scan, and both this hook's own `db.places`/`db.exercises` lookups and `useRack`'s scan
 * were, for a time, run once per SET.
 *
 * Final review round, item 1 moved the caller up a level instead: `ExerciseCard` now makes the one
 * `useRack` call per exercise and hands `rack` and `observed` down as props to every `SetRow` (and,
 * through it, `WeightEntry`) it renders — so a 4-set exercise runs this query, and the scan `useRack`
 * builds on top of it, once, not four times. Nothing outside this file calls `useRackEntry` directly
 * any more; it is still exported (and still exercised directly by `useRack.test.ts`) because it
 * remains the one place either lookup happens, not because anything else still needs to call past
 * `useRack` to reach it.
 *
 * `rack` resolves to the one entry that matches `exerciseKey`'s catalogue equipment (T16's
 * `selectEntry`) — a barbell exercise gets the barbell entry, a dumbbell exercise the dumbbell
 * entry, out of a rack that describes both. A `customName` key has no catalogue row, so its
 * equipment is `null`; `selectEntry` reads that as "no opinion" and falls back to the old
 * exactly-one-entry rule, which is also what an unsynced `exerciseId` row falls back to. Ambiguity
 * — no match, or more than one — still resolves to `null`: consulting the wrong entry's ladder
 * would be worse than consulting none. `chipsFor`'s `rack == null` branch is exactly the safe
 * fallback for "a rack we cannot yet identify", not a placeholder for one that was never wired.
 */
export function useRackEntry(placeId: string, exerciseKey: ExerciseKey): RackEntry | null {
  return useRackSelection(placeId, exerciseKey).rack
}

/** `useRackEntry` plus whether `null` means "ambiguous same-kind rack" rather than "no rack". One lookup. */
export function useRackSelection(placeId: string, exerciseKey: ExerciseKey): { rack: RackEntry | null; ambiguousKind: string | null } {
  const placeRow = useLiveQuery(() => db.places.get(placeId), [placeId])
  const exerciseId = 'exerciseId' in exerciseKey ? exerciseKey.exerciseId : null
  const exerciseRow = useLiveQuery(
    () => (exerciseId === null ? undefined : db.exercises.get(exerciseId)),
    [exerciseId],
  )

  return useMemo(() => {
    if (placeRow === undefined || placeRow.data.mode !== 'DESCRIBED') return { rack: null, ambiguousKind: null }
    const entries = parseRack(placeRow.data.equipment)
    const equipment = exerciseId === null || exerciseRow == null ? null : (parseExercise(exerciseRow)?.equipment ?? null)
    const unread = unreadKinds(placeRow.data.equipment)
    const rack = selectEntry(entries, equipment, unread)
    return { rack, ambiguousKind: rack == null ? findAmbiguousKind(entries, equipment, unread) : null }
  }, [placeRow, exerciseId, exerciseRow])
}

/**
 * The Dexie-touching half of screen 06 — the only file in `features/equipment/` allowed to read
 * the database, so `ladder.ts`, `inference.ts`, `summary.ts`, `chips.ts` and `corrections.ts` stay
 * pure and the rack editor (screen 09) can recompute them on every keystroke with no database
 * round trip.
 *
 * Called once per exercise, from `ExerciseCard` — not once per set. See `useRackEntry`'s doc above
 * for why that split matters and what changed (final review round, item 1).
 */
export function useRack(sessionId: string, placeId: string, exerciseKey: ExerciseKey, currentKg: number | null, dumbbell = false): Rack {
  const sessionRows = useLiveQuery(() => db.workoutSessions.toArray(), [])
  const { rack, ambiguousKind } = useRackSelection(placeId, exerciseKey)

  const exerciseKeyDep = keyOf(exerciseKey)

  // `exerciseKeyDep` stands in for `exerciseKey` itself, which is a fresh object every render.
  const observed = useMemo(() => {
    if (sessionRows === undefined) return null
    return observeLadder(sessionRows, placeId, exerciseKey)
  }, [sessionRows, placeId, exerciseKeyDep])
  const observedPerHand = useMemo(() => {
    if (!dumbbell || sessionRows === undefined) return null
    return observeLadder(sessionRows, placeId, exerciseKey, true)
  }, [sessionRows, placeId, exerciseKeyDep, dumbbell])

  const chips = useMemo(() => {
    const excludedToday = missingTodayFor(window.localStorage, sessionId)
    return chipsFor({ observed, rack, currentKg, excludedToday })
  }, [observed, rack, currentKg, sessionId])

  return { observed, observedPerHand, rack, ambiguousKind, chips }
}
