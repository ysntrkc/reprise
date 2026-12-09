import type { CatalogueExercise } from './catalogue'

/**
 * Exactly `GET /exercises`' parameter list, so the client never offers a query the API cannot
 * express — which costs nothing while the filtering is local, and costs a redesign the moment any
 * of it moves server-side or is asked of the MCP server.
 *
 * One value per facet, not many, for the same reason: `GET /exercises` takes a single value per
 * parameter.
 */
export type ExerciseCriteria = {
  /** Case-insensitive substring over the name. **Blank matches everything** — this is browsing. */
  q: string
  equipment: string | null
  /** Matched against `primaryMuscles` only, as the API documents. */
  muscle: string | null
  category: string | null
  level: string | null
  ownedOnly: boolean
}

export const EMPTY_CRITERIA: ExerciseCriteria = {
  q: '',
  equipment: null,
  muscle: null,
  category: null,
  level: null,
  ownedOnly: false,
}

/** A null criterion is "not filtering on this", never "match rows whose value is null". */
function matches(value: string | null, wanted: string | null): boolean {
  return wanted === null || value === wanted
}

const WORD_BREAK = /[^\p{L}\p{N}]/u

/** True when `needle` occurs in `name` starting at the name's start or right after a non-word character. */
function startsAWord(name: string, needle: string): boolean {
  for (let at = name.indexOf(needle); at >= 0; at = name.indexOf(needle, at + 1)) {
    if (at === 0 || WORD_BREAK.test(name.charAt(at - 1))) return true
  }
  return false
}

/**
 * How well a name matches a trimmed, lower-cased needle: 0 exact, 1 name prefix, 2 word start,
 * 3 substring, 4 every word of the needle present somewhere ("bench press" finds "Barbell Bench
 * Press - Medium Grip"), or -1 for no match.
 */
function matchTier(name: string, needle: string): number {
  const lower = name.toLowerCase()
  if (lower === needle) return 0
  if (lower.startsWith(needle)) return 1
  if (startsAWord(lower, needle)) return 2
  if (lower.includes(needle)) return 3
  return needle.split(/\s+/).every((token) => lower.includes(token)) ? 4 : -1
}

/**
 * Orders an already-filtered list for a typed search: an exact name match first, then matching
 * exercises the user has logged (most used first, ties by match tier, shorter names, A–Z), then
 * never-used matches by match tier, shorter names, A–Z. A blank query is browsing and keeps the
 * caller's order.
 */
export function rankExercises(
  list: CatalogueExercise[],
  q: string,
  usage: ReadonlyMap<string, number>,
): CatalogueExercise[] {
  const needle = q.trim().toLowerCase()
  if (needle.length === 0) return list
  const scored = new Map(list.map((exercise) => {
    const rawTier = matchTier(exercise.name, needle)
    const tier = rawTier < 0 ? 5 : rawTier
    const uses = rawTier < 0 ? 0 : Math.max(0, usage.get(exercise.id) ?? 0)
    const group = rawTier === 0 ? 0 : rawTier < 0 ? 3 : uses > 0 ? 1 : 2
    return [exercise.id, { group, uses, tier }]
  }))
  return list.slice().sort((a, b) => {
    const left = scored.get(a.id)!
    const right = scored.get(b.id)!
    return (left.group - right.group)
      || (right.uses - left.uses)
      || (left.tier - right.tier)
      || (a.name.length - b.name.length)
      || a.name.localeCompare(b.name)
  })
}

export function filterExercises(
  exercises: CatalogueExercise[],
  criteria: ExerciseCriteria,
): CatalogueExercise[] {
  const needle = criteria.q.trim().toLowerCase()

  return exercises
    .filter((exercise) => {
      if (needle.length > 0 && matchTier(exercise.name, needle) < 0) return false
      if (!matches(exercise.equipment, criteria.equipment)) return false
      if (!matches(exercise.category, criteria.category)) return false
      if (!matches(exercise.level, criteria.level)) return false
      if (criteria.muscle !== null && !exercise.primaryMuscles.includes(criteria.muscle)) return false
      if (criteria.ownedOnly && exercise.ownerId === null) return false
      return true
    })
    // A new array before sorting: `Array.prototype.sort` is in place, and `filter` has already
    // produced a fresh array here — spelled out so a later edit that drops the `filter` does not
    // silently start sorting the caller's array.
    .slice()
    .sort((a, b) => a.name.localeCompare(b.name))
}
