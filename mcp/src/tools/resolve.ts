import type { components } from '../api/types.js'
import type { RepriseClient } from '../client/RepriseClient.js'

type Schemas = components['schemas']
type Exercise = NonNullable<Schemas['CursorPageExerciseResponse']['items']>[number]
type Place = Schemas['PlaceResponse']

const MAX_PAGES = 5
const PAGE_SIZE = 50
const MAX_CLOSEST = 10

/**
 * `unique` carries the matched record's id and display name; `choose` carries plain text for the
 * model to act on (never an error) and means nothing may be sent until the caller picks an id.
 */
export type NameResolution = { kind: 'unique'; id: string; name: string } | { kind: 'choose'; text: string }

/** How every name is compared here and in the create-exercise collision check: trimmed, lower case. */
export const fold = (name: string | null | undefined): string => (name ?? '').trim().toLowerCase()

function describeExercise(e: Exercise): string {
  const equipment = e.equipment == null ? '' : `, ${e.equipment}`
  return `- ${e.name ?? 'Unnamed exercise'}${equipment} (id ${e.id ?? 'unknown'})`
}

/**
 * Resolves an exercise name to an id by searching at most five pages. A single exact match only
 * counts as unique when the search was exhausted; otherwise a later page could hold a second one.
 */
export async function resolveExerciseName(client: RepriseClient, name: string): Promise<NameResolution> {
  const wanted = fold(name)
  const seen: Exercise[] = []
  const exact: Exercise[] = []
  let cursor: string | undefined
  let hasMore = false
  for (let n = 0; n < MAX_PAGES; n++) {
    const page: Schemas['CursorPageExerciseResponse'] = await client.get('/exercises', { q: name, limit: PAGE_SIZE, cursor })
    for (const item of page.items ?? []) {
      seen.push(item)
      if (fold(item.name) === wanted) exact.push(item)
    }
    hasMore = page.hasMore === true && page.nextCursor != null
    if (!hasMore) break
    cursor = page.nextCursor
  }
  const [only] = exact
  if (exact.length === 1 && only?.id != null && !hasMore) return { kind: 'unique', id: only.id, name: only.name ?? name }
  if (exact.length === 1 && only != null) {
    return {
      kind: 'choose',
      text: `Found "${name}" but could not confirm it is the only exercise with that name. Call again with exerciseId to pick one:\n${describeExercise(only)}`,
    }
  }
  if (exact.length > 1) {
    return { kind: 'choose', text: `Several exercises are named "${name}". Call again with the exerciseId of the one you mean:\n${exact.map(describeExercise).join('\n')}` }
  }
  if (seen.length === 0) return { kind: 'choose', text: `No exercises found matching "${name}". Try another name, or search_exercises to find its id.` }
  return {
    kind: 'choose',
    text: `No exercise is named exactly "${name}". Closest matches; call again with the exerciseId of the one you mean:\n${seen.slice(0, MAX_CLOSEST).map(describeExercise).join('\n')}`,
  }
}

function describePlace(p: Place): string {
  return `- ${p.name ?? 'Unnamed place'} (id ${p.id ?? 'unknown'})`
}

/**
 * Resolves a place name to an id with one `GET /places` (a plain array of the caller's active
 * places; the server omits archived ones). Only a single case-insensitive, trimmed exact match is
 * unique; anything else returns text that lists what the caller has, so nothing is ever guessed.
 */
export async function resolvePlaceName(client: RepriseClient, name: string): Promise<NameResolution> {
  const wanted = fold(name)
  const places = await client.get<Place[]>('/places')
  const exact = places.filter((p) => fold(p.name) === wanted)
  const [only] = exact
  if (exact.length === 1 && only?.id != null) return { kind: 'unique', id: only.id, name: only.name ?? name }
  if (exact.length > 1) {
    return { kind: 'choose', text: `Several places are named "${name}". Call again with the placeId of the one you mean:\n${exact.map(describePlace).join('\n')}` }
  }
  if (places.length === 0) {
    return { kind: 'choose', text: `You have no places, so "${name}" cannot be matched. Places are created in the Reprise app; omit the place to continue without one.` }
  }
  return {
    kind: 'choose',
    text: `No place is named "${name}". Your places; call again with the placeId of the one you mean:\n${places.map(describePlace).join('\n')}`,
  }
}

/** A lookup that failed before anything was written; carries the scope that lookup needs. */
export class ResolveFailure extends Error {
  constructor(
    readonly cause: unknown,
    readonly scope: string,
  ) {
    super('name resolution failed')
  }
}

export async function lookup(resolve: () => Promise<NameResolution>, scope: string): Promise<NameResolution> {
  try {
    return await resolve()
  } catch (err) {
    throw new ResolveFailure(err, scope)
  }
}

type EntryResolution = { ids: string[]; names: (string | undefined)[] } | { choose: string[] }

/** A place given by id, resolved by name, or none; a string is candidate text, and nothing may be sent then. */
type PlaceResolution = { id: string; name?: string } | undefined | string

export async function resolvePlace(client: RepriseClient, place?: string, placeId?: string | null): Promise<PlaceResolution> {
  if (place != null) {
    const found = await lookup(() => resolvePlaceName(client, place), 'places:read')
    return found.kind === 'choose' ? found.text : { id: found.id, name: found.name }
  }
  return placeId == null ? undefined : { id: placeId }
}

/** Every candidate text, exercises first, then what the call did not do. */
export function chooseText(exercises: EntryResolution, place: PlaceResolution, tail: string): string {
  const choose = [...('choose' in exercises ? exercises.choose : []), ...(typeof place === 'string' ? [place] : [])]
  return `${choose.join('\n\n')}\n${tail}`
}

interface EntryRef {
  readonly exerciseId?: string | undefined
  readonly exerciseName?: string | undefined
}

/**
 * Resolves every entry's exercise: an id passes through (its name stays undefined), a name is looked
 * up once per distinct trimmed, lower-cased spelling. Returns the candidate texts when any name
 * needs choosing; nothing has been written either way.
 */
export async function resolveExerciseEntries(client: RepriseClient, entries: readonly EntryRef[]): Promise<EntryResolution> {
  const byName = new Map<string, NameResolution>()
  const choose: string[] = []
  const ids: string[] = []
  const names: (string | undefined)[] = []
  for (const e of entries) {
    if (e.exerciseId != null) {
      ids.push(e.exerciseId)
      names.push(undefined)
      continue
    }
    const name = e.exerciseName ?? ''
    const key = fold(name)
    let found = byName.get(key)
    if (found === undefined) {
      found = await lookup(() => resolveExerciseName(client, name), 'exercises:read')
      byName.set(key, found)
      if (found.kind === 'choose') choose.push(found.text)
    }
    if (found.kind === 'unique') {
      ids.push(found.id)
      names.push(found.name)
    }
  }
  return choose.length > 0 ? { choose } : { ids, names }
}
