import type { RackEntry } from './model'

/**
 * Catalogue equipment to the rack kinds that could serve it. Only the entries a rack can actually
 * describe appear: 'cable', 'machine' and 'body only' are deliberately absent, because no rack kind
 * serves them and an exercise using one should consult no ladder at all.
 */
const RACK_KINDS: Readonly<Record<string, readonly string[]>> = {
  barbell: ['BARBELL'],
  'e-z curl bar': ['BARBELL'],
  dumbbell: ['LOADABLE_DUMBBELL', 'FIXED_DUMBBELL'],
}

/**
 * `null` means "no opinion" — the equipment itself is absent, as for a custom exercise with no
 * catalogue row, and `selectEntry` falls back to the old single-entry rule. A non-null equipment
 * that names no rack kind (`'cable'`, `'machine'`, `'body only'`, ...) is a different case and
 * returns `[]`, not `null`: the rack has an opinion here, and the opinion is "nothing on this rack
 * serves it" (R49) — `[]` forces `selectEntry` to `null` regardless of how many entries the place
 * has, rather than falling back to a single entry that has nothing to do with the exercise.
 */
export function rackKindsFor(equipment: string | null): readonly string[] | null {
  if (equipment == null) return null
  return RACK_KINDS[equipment.toLowerCase()] ?? []
}

/**
 * The one entry that serves this exercise, or `null`. Ambiguity always resolves to `null`: the
 * rule this replaces was "exactly one entry or nothing", and consulting the wrong ladder is worse
 * than consulting none.
 *
 * `unread` lists the kinds of entries this client cannot read (`unreadKinds`: malformed or future entries, with or without a unit).
 * They still count: with any present the single-entry fallback is off, and one whose kind could
 * serve the exercise makes the choice ambiguous.
 */
export function selectEntry(
  entries: RackEntry[],
  equipment: string | null,
  unread: readonly string[] = [],
): RackEntry | null {
  const kinds = rackKindsFor(equipment)
  if (kinds == null) return entries.length === 1 && unread.length === 0 ? entries[0]! : null
  if (unread.some((kind) => kinds.includes(kind))) return null
  const matches = entries.filter((entry) => kinds.includes(entry.kind))
  return matches.length === 1 ? matches[0]! : null
}

/** Hardware names for display; unknown server-valid kinds remain readable. */
export function kindName(kind: string): string {
  const names: Readonly<Record<string, string>> = {
    BARBELL: 'Barbell', LOADABLE_DUMBBELL: 'Loadable dumbbells', FIXED_DUMBBELL: 'Fixed dumbbells',
  }
  return names[kind] ?? kind.toLowerCase().split('_')
    .map((word) => word.charAt(0).toUpperCase() + word.slice(1)).join(' ')
}

/** Two entries of one kind, named for the same-kind notices: "barbells", "sets of loadable dumbbells". */
export function pairName(kind: string): string {
  if (kind === 'BARBELL') return 'barbells'
  if (kind.endsWith('DUMBBELL')) return `sets of ${kindName(kind).toLowerCase()}`
  return `${kindName(kind).toLowerCase()} entries`
}

/** Unknown kinds keep their stored count at the caller. */
export function implementCountFor(kind: string): 1 | 2 | undefined {
  if (kind === 'BARBELL') return 1
  if (kind === 'LOADABLE_DUMBBELL' || kind === 'FIXED_DUMBBELL') return 2
  return undefined
}

/**
 * The kind that makes selection ambiguous (two or more entries of one kind this exercise could use,
 * counting unreadable ones), or null. Distinguishes "two barbells here" from "no rack described": the
 * session shows a notice and offers no rack suggestions for the former.
 */
export function ambiguousKind(entries: RackEntry[], equipment: string | null, unread: readonly string[] = []): string | null {
  const kinds = rackKindsFor(equipment)
  if (kinds == null) return null
  const all = [...entries.map((entry) => entry.kind), ...unread]
  return kinds.find((kind) => all.filter((k) => k === kind).length > 1) ?? null
}
