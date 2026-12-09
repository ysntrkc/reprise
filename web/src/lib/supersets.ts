import { uuidv7 } from './uuidv7'

/**
 * The superset adjacency rule, shared by the session screen and the routine editor.
 *
 * V15 defines a superset as **adjacent** entries (by `orderIndex`) sharing a `supersetGroup`
 * value. The server enforces the same rule in `com.reprise.routine.SupersetGroups.clearDangling`,
 * and keeps its routine and session copies deliberately apart because `RoutineExercise` and
 * `SessionExercise` are "separate aggregates with separate lifecycles and no supertype".
 *
 * That argument does not cross the language boundary. Its load-bearing clause is about Java's
 * nominal typing; TypeScript is structural, so one function over `Groupable` couples
 * `RoutineExerciseDraft` and `SessionExerciseDraft` no more tightly than two copies would — and a
 * rule stated once cannot drift from itself.
 *
 * **Callers must renumber `orderIndex` densely from zero before calling.** `groupAdjacent` sorts
 * by `orderIndex`, so a list whose array order and `orderIndex` disagree — which is exactly the
 * state a reorder leaves react-hook-form's field array in — groups by the stale value.
 * `SessionPage.reorderExercises` already renumbers before it calls; the routine editor does the
 * same (Task 7).
 */

/**
 * The minimum a value needs to take part in the rule.
 *
 * `supersetGroup` admits `undefined` as well as `null` because the data genuinely contains both:
 * `api/src/main/resources/application.yml` sets `default-property-inclusion: non_null`, so Jackson
 * omits a null `supersetGroup` from the JSON response entirely rather than serialising it as
 * `null`. A row pulled into the Dexie mirror and cast in `exercisesFromRowData` therefore carries
 * `supersetGroup: undefined`, not `null`, whenever the server has no group for it — and the rule
 * must treat that exactly like `null`, or every ungrouped adjacent pair reports as linked (see the
 * nullish comparisons below).
 */
export type Groupable = {
  orderIndex: number
  supersetGroup: string | null | undefined
}

export type ExerciseGroup<T extends Groupable> = {
  /** Null for an exercise that stands alone. */
  supersetGroup: string | null
  exercises: T[]
}

/**
 * Fold an ordered list into display units. Two entries carrying the same key with something
 * between them are two units, not one: merging them would reorder the list on screen against what
 * the user arranged. A null key never joins anything, including another null.
 */
export function groupAdjacent<T extends Groupable>(exercises: T[]): ExerciseGroup<T>[] {
  const ordered = [...exercises].sort((a, b) => a.orderIndex - b.orderIndex)

  return ordered.reduce<ExerciseGroup<T>[]>((groups, exercise) => {
    const previous = groups[groups.length - 1]
    // `!= null` (loose) is deliberate here, the one place in this codebase it is: `null` and
    // `undefined` both mean "no group" (see the `Groupable` doc comment), and `!==` against only
    // `null` would let two entries that are each `undefined` compare equal to each other and
    // report a join neither of them has.
    const joins =
      previous !== undefined &&
      exercise.supersetGroup != null &&
      previous.supersetGroup === exercise.supersetGroup

    return joins
      ? [...groups.slice(0, -1), { ...previous, exercises: [...previous.exercises, exercise] }]
      : // `ExerciseGroup.supersetGroup` is `string | null` (undefined is an input concept, not a
        // display one), so an `undefined` element key is normalised to `null` for the group here —
        // `!= null` above already treats them the same for the join decision.
        [...groups, { supersetGroup: exercise.supersetGroup ?? null, exercises: [exercise] }]
  }, [])
}

/**
 * Clear every key no adjacent neighbour shares — a superset of one is not a superset.
 *
 * The server runs this on every write. The client must run it too, and not only for tidiness: the
 * client writes the mirror optimistically with the payload it queues, so a stranded key means the
 * server clears it and the client does not, leaving the mirror holding a grouping the server has
 * never had until some later pull overwrites the row — with no conflict, error or dead letter to
 * surface it.
 */
export function clearDangling<T extends Groupable>(exercises: T[]): T[] {
  return groupAdjacent(exercises).flatMap((group) => {
    if (group.exercises.length > 1) return group.exercises
    const [only] = group.exercises
    // `== null` (loose): an already-`undefined` group (an omitted field from a pulled row) is
    // already "no group" and needs no rewrite, same as an already-`null` one.
    if (only === undefined || only.supersetGroup == null) return group.exercises
    return [{ ...only, supersetGroup: null }]
  })
}

/** Whether gap `gap` — between entries `gap` and `gap + 1` — is currently a join. */
export function isLinkedAt<T extends Groupable>(exercises: T[], gap: number): boolean {
  const before = exercises[gap]
  const after = exercises[gap + 1]
  if (before === undefined || after === undefined) return false
  // `!= null` (loose), same reasoning as `groupAdjacent`: `undefined` (an omitted field from a
  // pulled row) and `null` both mean "no group", and two `undefined`s must not compare equal.
  return before.supersetGroup != null && before.supersetGroup === after.supersetGroup
}

/**
 * The contiguous run of already-linked entries that a join at `gap` would produce, as `[lo, hi]`.
 * Walking outward from the gap is what makes linking two existing groups a merge rather than a
 * third group neither side can hold.
 */
function runAround<T extends Groupable>(exercises: T[], gap: number): [number, number] {
  let lo = gap
  while (lo > 0 && isLinkedAt(exercises, lo - 1)) lo -= 1
  let hi = gap + 1
  while (hi + 1 < exercises.length && isLinkedAt(exercises, hi)) hi += 1
  return [lo, hi]
}

/**
 * Join the two entries either side of `gap` into one unit.
 *
 * The key is taken from whichever end of the resulting run already carries one, and only minted
 * when neither does. Minting unconditionally would give the shared entry two keys to hold, and one
 * of the user's two joins would vanish on the next render.
 */
export function linkAt<T extends Groupable>(exercises: T[], gap: number): T[] {
  if (exercises[gap] === undefined || exercises[gap + 1] === undefined) return exercises
  if (isLinkedAt(exercises, gap)) return exercises

  const [lo, hi] = runAround(exercises, gap)
  const key = exercises[lo]!.supersetGroup ?? exercises[hi]!.supersetGroup ?? uuidv7()

  return exercises.map((exercise, index) =>
    index >= lo && index <= hi ? { ...exercise, supersetGroup: key } : exercise,
  )
}

/**
 * Split the unit at `gap`. Everything from `gap + 1` rightward through the old run takes a fresh
 * key, then {@link clearDangling} reduces whichever side is left as a run of one back to null.
 */
export function unlinkAt<T extends Groupable>(exercises: T[], gap: number): T[] {
  if (!isLinkedAt(exercises, gap)) return exercises

  const [, hi] = runAround(exercises, gap)
  const key = uuidv7()
  const split = exercises.map((exercise, index) =>
    index >= gap + 1 && index <= hi ? { ...exercise, supersetGroup: key } : exercise,
  )
  return clearDangling(split)
}
