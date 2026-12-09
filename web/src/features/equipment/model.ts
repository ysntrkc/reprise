import { z } from 'zod'

/**
 * The rack document as this client reads it. Parsed, never cast: `places.equipment` is a jsonb
 * column the server validates for shape but does not interpret, so its contents reach here as
 * `unknown` and become typed only by passing through this file.
 *
 * A place nobody has described carries no `equipment` key at all — the server omits nulls — so the
 * absence checks here are `== null`, never `=== null`.
 */
const plateSchema = z.object({
  sizeKg: z.number().positive(),
  /**
   * How many the place owns **in total, across every implement**. Screen 09: "total, both
   * handles". Capped at 100: this comes from a user-editable stepper the rack editor recomputes on
   * every keystroke, no real gym owns more than 100 of one plate size, and bounding it here — at
   * the parse boundary — keeps `ladder.ts`'s arithmetic simple and finite by construction rather
   * than needing its own defensive cap. An entry that exceeds this drops itself via the existing
   * one-bad-entry-drops-itself path: visible and recoverable, not silently truncated.
   */
  count: z.number().int().nonnegative().max(100),
})

const modeSchema = z.enum(['PLENTIFUL', 'COUNT', 'RANGE'])
/** 1 for a barbell, 2 for a matched pair of dumbbells. Divides the inventory — see `ladder.ts`. */
const implementCountSchema = z.number().int().positive()
const additionsSchema = z.array(z.number().positive()).nullish().transform((v) => v ?? [])

const entrySchema = z.object({
  kind: z.string().min(1),
  mode: modeSchema,
  baseKg: z.number().nonnegative(),
  implementCount: implementCountSchema,
  stepKg: z.number().positive().nullish().transform((v) => v ?? null),
  minKg: z.number().nonnegative().nullish().transform((v) => v ?? null),
  maxKg: z.number().positive().nullish().transform((v) => v ?? null),
  plates: z.array(plateSchema).nullish().transform((v) => v ?? []),
  additions: additionsSchema,
  exclusions: additionsSchema,
})

/** At most this many plate sizes in one native entry — a rack editor row, not a catalogue. */
export const MAX_NATIVE_PLATE_SIZES = 12
/** Sanity bound on a native number, so integer sub-unit arithmetic is always safe. */
export const MAX_NATIVE_NUMBER = 100_000

/** A plate of a native-unit entry: `size` is in the entry's own unit (never converted on read). */
const nativePlateSchema = z.object({
  size: z.number().positive().max(MAX_NATIVE_NUMBER),
  count: plateSchema.shape.count,
})

const nativeAdditionsSchema = z.array(z.number().positive().max(MAX_NATIVE_NUMBER)).nullish().transform((v) => v ?? [])

const nativeSchema = z.object({
  kind: z.string().min(1),
  mode: modeSchema,
  unit: z.enum(['kg', 'lb']),
  base: z.number().nonnegative().max(MAX_NATIVE_NUMBER),
  implementCount: implementCountSchema,
  step: z.number().positive().max(MAX_NATIVE_NUMBER).nullish().transform((v) => v ?? null),
  min: z.number().nonnegative().max(MAX_NATIVE_NUMBER).nullish().transform((v) => v ?? null),
  max: z.number().positive().max(MAX_NATIVE_NUMBER).nullish().transform((v) => v ?? null),
  plates: z.array(nativePlateSchema).max(MAX_NATIVE_PLATE_SIZES).nullish().transform((v) => v ?? []),
  additions: nativeAdditionsSchema,
  exclusions: nativeAdditionsSchema,
})

export type Plate = z.infer<typeof plateSchema>
export type NativePlate = z.infer<typeof nativePlateSchema>
export type RackMode = z.infer<typeof modeSchema>
export type WeightUnit = 'kg' | 'lb'
/** The legacy wire form: kilograms, `*Kg` names, no `unit`. Never rewritten to the native form. */
export type LegacyRackEntry = z.infer<typeof entrySchema> & { unit?: undefined }
/**
 * The native wire form (sub-project 46, D2): `unit`, `base`, `step`, `min`, `max`, plate `size`, all
 * in `unit` and never converted on read. Its numbers have no `*Kg` name on purpose.
 */
export type NativeRackEntry = z.infer<typeof nativeSchema>
export type RackEntry = LegacyRackEntry | NativeRackEntry

export const isNative = (entry: RackEntry): entry is NativeRackEntry => entry.unit !== undefined
export const unitOf = (entry: { unit?: WeightUnit }): WeightUnit => entry.unit ?? 'kg'
/** (kind, effective unit); an absent unit is kilograms. */
export const identityOf = (entry: { kind: string; unit?: WeightUnit }): string => `${entry.kind}|${unitOf(entry)}`

const has = (record: Record<string, unknown>, key: string): boolean => record[key] != null

const plateRecords = (entry: Record<string, unknown>): Record<string, unknown>[] =>
  Array.isArray(entry.plates)
    ? entry.plates.filter((p): p is Record<string, unknown> => typeof p === 'object' && p !== null)
    : []

/** Hundredths of the unit, if `value` is exactly representable there. */
function hundredths(value: number): number | null {
  const scaled = value * 100
  const rounded = Math.round(scaled)
  return Math.abs(scaled - rounded) < 1e-6 ? rounded : null
}

/** lb whole loads sit on the 0.1 lb grid and plate sizes on 0.05 lb: pairs then land on 0.1. Never rounded into validity. */
export const onGrid = (value: number, stepHundredths: number): boolean => {
  const h = hundredths(value)
  return h !== null && h % stepHundredths === 0
}

function nativeIsValid(entry: NativeRackEntry): boolean {
  const sizes = entry.plates.map((plate) => plate.size)
  if (new Set(sizes).size !== sizes.length) return false
  if (entry.unit !== 'lb') return true
  const loads = [entry.base, entry.step, entry.min, entry.max, ...entry.additions, ...entry.exclusions]
  return loads.every((v) => v == null || onGrid(v, 10)) && sizes.every((size) => onGrid(size, 5))
}

function readNative(raw: Record<string, unknown>): NativeRackEntry | null {
  // One entry is either form: a legacy name beside a unit is a mixed document, not kilograms.
  if (['baseKg', 'stepKg', 'minKg', 'maxKg'].some((key) => has(raw, key))) return null
  if (plateRecords(raw).some((plate) => has(plate, 'sizeKg'))) return null
  const parsed = nativeSchema.safeParse(raw)
  return parsed.success && nativeIsValid(parsed.data) ? parsed.data : null
}

function readLegacy(raw: Record<string, unknown>): LegacyRackEntry | null {
  if (['base', 'step', 'min', 'max'].some((key) => has(raw, key))) return null
  if (plateRecords(raw).some((plate) => has(plate, 'size'))) return null
  const parsed = entrySchema.safeParse(raw)
  return parsed.success ? parsed.data : null
}

/**
 * A modelled entry, or null. An entry naming a `unit` is read as the native form only; anything
 * malformed or from a future client is null and stays raw (`mergeRack` carries it, `unreadKinds`
 * makes selection treat it as present).
 */
function readEntry(entry: unknown): RackEntry | null {
  if (typeof entry !== 'object' || entry === null || Array.isArray(entry)) return null
  const raw = entry as Record<string, unknown>
  return raw.unit != null ? readNative(raw) : readLegacy(raw)
}

/**
 * One malformed entry drops itself rather than the whole rack: the other entries still describe
 * real equipment, and losing them would turn a typo into a place that suddenly knows nothing.
 * Duplicate identities are all returned — nothing here collapses entries.
 *
 * This is the READ path only. Never persist its result in place of the stored document — it drops
 * what it cannot read; `mergeRack` is the write path.
 */
export function parseRack(value: unknown): RackEntry[] {
  if (value == null) return []
  const asArray = z.array(z.unknown()).safeParse(value)
  if (!asArray.success) return []
  return asArray.data.flatMap((entry) => {
    const parsed = readEntry(entry)
    return parsed ? [parsed] : []
  })
}

const plateSizeOf = (plate: Record<string, unknown>): unknown => plate.size ?? plate.sizeKg

/** The edited entry over its stored copy; fields and plate fields the editor does not model survive. */
function overStored(storedRaw: unknown, edited: RackEntry): object {
  // A stored copy in the other wire form is replaced, never merged: that would mix `baseKg` with `unit`.
  const sameForm = typeof storedRaw === 'object' && storedRaw !== null && ((storedRaw as { unit?: unknown }).unit != null) === isNative(edited)
  const stored = sameForm ? storedRaw : undefined
  const storedPlates = new Map<unknown, object>()
  if (typeof stored === 'object' && stored !== null) {
    for (const plate of plateRecords(stored as Record<string, unknown>)) {
      if (!storedPlates.has(plateSizeOf(plate))) storedPlates.set(plateSizeOf(plate), plate)
    }
  }
  const plates = (edited.plates as (Plate | NativePlate)[]).map((plate) => ({
    ...storedPlates.get('size' in plate ? plate.size : plate.sizeKg),
    ...plate,
  }))
  return { ...stored, ...edited, plates }
}

/**
 * The document to write after the rack editor changed `edited` (the entries `parseRack` returned,
 * edited). Entries match their stored copy by (kind, effective unit), plates by native size.
 * Everything the editor did not model survives (46a D7 ii): fields of an edited entry and of its
 * plates that the schemas strip are kept from the stored copy, and stored entries `parseRack`
 * cannot read are appended after the edited ones. A legacy entry the user removed is gone.
 *
 * Removal of a native entry is never inferred from omission (46b; explicit removal is the place
 * writer's job): a modelled native entry the edit lacks is kept as stored. An identity stored more
 * than once is ambiguous, so every stored copy is kept untouched and edits to that identity are not
 * applied — the editor must resolve it deliberately, not silently lose one copy.
 *
 * `removed` holds the (kind|unit) identities the user explicitly removed; only those native entries
 * are dropped, and an identity the edit still carries wins over its removal.
 */
export function mergeRack(stored: unknown, edited: RackEntry[], removed: readonly string[] = []): unknown[] {
  const items = (Array.isArray(stored) ? (stored as unknown[]) : []).map((raw) => ({ raw, parsed: readEntry(raw) }))
  const counts = new Map<string, number>()
  for (const { parsed } of items) if (parsed) counts.set(identityOf(parsed), (counts.get(identityOf(parsed)) ?? 0) + 1)
  const ambiguous = (id: string) => (counts.get(id) ?? 0) > 1
  const storedById = new Map(items.flatMap(({ raw, parsed }) => (parsed ? [[identityOf(parsed), raw] as const] : [])).reverse())

  const editedIds = new Set<string>()
  const out: unknown[] = []
  for (const entry of edited) {
    const id = identityOf(entry)
    if (ambiguous(id)) continue
    out.push(overStored(editedIds.has(id) ? undefined : storedById.get(id), entry))
    editedIds.add(id)
  }
  for (const { raw, parsed } of items) {
    if (parsed === null) out.push(raw)
    else if (ambiguous(identityOf(parsed)) || (isNative(parsed) && !editedIds.has(identityOf(parsed)) && !removed.includes(identityOf(parsed)))) out.push(raw)
  }
  return out
}

/**
 * The kinds of entries that `parseRack` cannot model (malformed, or from a future client), whether
 * or not they name a unit. Selection must treat them as present: with one hidden, a lone remaining entry
 * would otherwise win the single-entry fallback, or a same-kind pair would reduce to one of them —
 * a wrong ladder for a rack the user described differently.
 */
export function unreadKinds(value: unknown): string[] {
  if (!Array.isArray(value)) return []
  return value.flatMap((entry: unknown) => {
    const e = entry as { kind?: unknown } | null
    const unread = e != null && typeof e === 'object' && !Array.isArray(e) && readEntry(entry) === null
    return unread ? [typeof e.kind === 'string' ? e.kind : ''] : []
  })
}
