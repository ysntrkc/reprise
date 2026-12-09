import { kgToUnit, storableKgIn } from './ladder'
import { identityOf, isNative, MAX_NATIVE_NUMBER, onGrid, type LegacyRackEntry, type RackEntry, type WeightUnit } from './model'
import { inSessionDomain } from './storable'

const key = (sessionId: string) => `reprise.missingToday.${sessionId}`

/**
 * "Missing today" — this session only.
 *
 * Deliberately NOT synced. It is not a fact about the gym; it is a fact about one afternoon, and
 * putting it in the conflict channel would give the sync layer a value that expires before a
 * second device is likely to see it. `localStorage`, keyed by session id and namespaced
 * `reprise.missingToday.<sessionId>`, is the same idiom `useRestTimer` already uses for its end
 * instant: per-device, survives a reload, dies with the context it describes. The `Storage` object
 * is taken as a parameter — never read from `window` in here — so tests can inject one, matching
 * `restTimer.ts`'s `readRestTimer`/`writeRestTimer`.
 *
 * Every accessor is wrapped in try/catch: a private window, cleared site data, or a browser
 * blocking storage makes the accessor itself throw, and a failed correction must never break
 * logging a set. On failure the chip simply stays — this degrades to a no-op, not a crash.
 */
export function missingToday(storage: Storage, sessionId: string, weightKg: number): void {
  const current = missingTodayFor(storage, sessionId)
  if (current.includes(weightKg)) return
  try {
    storage.setItem(key(sessionId), JSON.stringify([...current, weightKg]))
  } catch {
    // A private window or blocked site data is not a reason to fail a set. The chip simply stays.
  }
}

export function restoreToday(storage: Storage, sessionId: string, weightKg: number): void {
  try {
    storage.setItem(key(sessionId), JSON.stringify(missingTodayFor(storage, sessionId).filter((kg) => kg !== weightKg)))
  } catch {
    // A failed correction must never break logging a set.
  }
}

export function missingTodayFor(storage: Storage, sessionId: string): number[] {
  try {
    const raw = storage.getItem(key(sessionId))
    if (raw == null) return []
    const parsed: unknown = JSON.parse(raw)
    return Array.isArray(parsed) ? parsed.filter((value): value is number => typeof value === 'number') : []
  } catch {
    return []
  }
}

/**
 * A permanent correction on a place that has never been described CREATES the description, in
 * Plentiful mode carrying only the correction — the "without opening settings" clause taken
 * literally.
 *
 * This module is pure and returns `RackEntry[]` only: it never touches Dexie or the outbox, and it
 * does NOT flip the owning place's `mode` to `DESCRIBED`. That flip is a write-path concern for
 * whichever caller persists the returned entries — a later task's job, not this one's.
 *
 * Returns new objects throughout; nothing passed in is mutated.
 */
type Field = 'additions' | 'exclusions'
type Target = { unit?: WeightUnit; unread?: readonly string[] }

/**
 * The entries with `field` of the ONE entry identified by (kind, unit) changed to include `value`
 * (its own unit: kg for legacy). Refuses, returning the input untouched, when the choice would be a
 * guess: an unreadable entry of that kind exists, the (kind, unit) identity is held by more than one
 * entry (a legacy kg beside a native kg), or the kind is described only in another unit — a kind-only
 * mutation must never edit, or invent, a second hardware description.
 */
function apply(entries: RackEntry[], kind: string, unit: WeightUnit, value: number, field: Field, unread: readonly string[]): RackEntry[] {
  if (unread.includes(kind)) return entries
  const same = entries.filter((entry) => entry.kind === kind)
  if (same.length === 0) {
    // Only a kilogram legacy entry is ever synthesised; a pound rack is never invented from the account unit.
    if (unit !== 'kg') return entries
    const created: LegacyRackEntry = {
      kind, mode: 'PLENTIFUL', baseKg: 0, implementCount: 1, stepKg: null, minKg: null, maxKg: null, plates: [],
      additions: field === 'additions' ? [value] : [], exclusions: field === 'exclusions' ? [value] : [],
    }
    return [...entries, created]
  }
  const id = `${kind}|${unit}`
  const hits = same.filter((entry) => identityOf(entry) === id)
  if (hits.length !== 1) return entries
  const target = hits[0]!
  if (target[field].includes(value)) return entries
  return entries.map((entry) => (entry === target ? { ...entry, [field]: [...entry[field], value] } : entry))
}

const nativeValueOk = (value: number, unit: WeightUnit): boolean =>
  Number.isFinite(value) && value > 0 && value <= MAX_NATIVE_NUMBER && (unit === 'kg' || onGrid(value, 10))

/** A correction stated in the entry's own unit (a rung the user typed or picked there). */
function nativeCorrection(entries: RackEntry[], kind: string, unit: WeightUnit, value: number, field: Field, unread: readonly string[]): RackEntry[] {
  if (!nativeValueOk(value, unit)) return entries
  return apply(entries, kind, unit, value, field, unread)
}

export const withNativeExclusion = (entries: RackEntry[], kind: string, unit: WeightUnit, value: number, unread: readonly string[] = []): RackEntry[] =>
  nativeCorrection(entries, kind, unit, value, 'exclusions', unread)

export const withNativeAddition = (entries: RackEntry[], kind: string, unit: WeightUnit, value: number, unread: readonly string[] = []): RackEntry[] =>
  nativeCorrection(entries, kind, unit, value, 'additions', unread)

/**
 * A stored session load (kg) corrected on the (kind, unit) entry. Legacy kg keeps its old unbounded
 * contract. A native entry stores its own unit: the generated load converts back to the exact native
 * rung it came from (`kgToUnit` returns that rung only when it round-trips to this very load), and a
 * load that is no rung, or cannot be stored, is refused rather than rounded into different hardware.
 */
function withCorrection(entries: RackEntry[], kind: string, weightKg: number, field: Field, target: Target): RackEntry[] {
  const unit = target.unit ?? 'kg'
  const unread = target.unread ?? []
  const hit = entries.find((entry) => entry.kind === kind && identityOf(entry) === `${kind}|${unit}`)
  if (hit == null || !isNative(hit)) return apply(entries, kind, unit, weightKg, field, unread)
  if (!inSessionDomain(weightKg)) return entries
  const value = kgToUnit(weightKg, unit)
  if (storableKgIn(value, unit) !== weightKg) return entries
  return nativeCorrection(entries, kind, unit, value, field, unread)
}

export const withExclusion = (entries: RackEntry[], kind: string, weightKg: number, target: Target = {}): RackEntry[] =>
  withCorrection(entries, kind, weightKg, 'exclusions', target)

export const withAddition = (entries: RackEntry[], kind: string, weightKg: number, target: Target = {}): RackEntry[] =>
  withCorrection(entries, kind, weightKg, 'additions', target)
