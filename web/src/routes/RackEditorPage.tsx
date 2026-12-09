import { useEffect, useRef, useState } from 'react'
import { useLiveQuery } from 'dexie-react-hooks'
import { Link, useNavigate, useParams } from 'react-router'
import Button from '../components/ui/Button'
import RackEditor from '../components/place/RackEditor'
import Skeleton from '../components/ui/Skeleton'
import { TOUCH_MIN_CLASS } from '../components/ui/touch'
import { db } from '../db/schema'
import { newEntryFor, validateEntry } from '../features/equipment/draft'
import { implementCountFor, kindName, pairName } from '../features/equipment/kinds'
import { identityOf, isNative, parseRack, unitOf, unreadKinds, type RackEntry, type WeightUnit } from '../features/equipment/model'
import { describePlace, type NativeRemoval } from '../features/place/writes'

/** What the editor starts from; `entries` leaves out identities stored twice, which it cannot edit. */
type MirroredPlace = {
  name: string
  entries: RackEntry[]
  duplicates: { kind: string; unit: WeightUnit }[]
  unread: string[]
  version: number
}

/**
 * `[A-Z_]{1,32}` is `RackEntryDto.kind`'s exact server-side pattern
 * (`api/src/main/java/com/reprise/place/dto/RackEntryDto.java`) — validated as a pattern rather
 * than a closed enum there deliberately, so a bundle newer than the server can describe a kind the
 * server has never heard of. `features/equipment/kinds.ts`'s `RACK_KINDS` is what resolves an
 * exercise's catalogue `equipment` string to one of these (commit 06441c5, which rewrote the
 * comment on `useRack.ts` this one used to cite as still-open) — and it maps only
 * `barbell`/`e-z curl bar` to `BARBELL` and `dumbbell` to `LOADABLE_DUMBBELL`/`FIXED_DUMBBELL`,
 * deliberately naming no kind for `cable`, `machine` or `body only` equipment (`kinds.ts`'s own
 * comment: "no rack kind serves them"). Free text here would still let a typo or a lowercase word
 * reach the push endpoint, fail `@Pattern`, and dead-letter as MALFORMED with no way back short of
 * retyping it exactly right — so a fixed list stays the answer — but the list below is bounded to
 * the kinds `RACK_KINDS` can actually resolve TO, not the server's whole pattern: a kind nothing
 * maps to (`KETTLEBELL`, `MACHINE`, `CABLE`, `OTHER`) would describe a rack `selectEntry` can never
 * return for any exercise — no chips, no tray bounding, ever. Growing this list means growing
 * `RACK_KINDS` first.
 */
const KNOWN_KINDS: readonly string[] = [
  'BARBELL',
  'LOADABLE_DUMBBELL',
  'FIXED_DUMBBELL',
]

const UNIT_NAMES: Record<WeightUnit, string> = { kg: 'kilograms', lb: 'pounds' }

function useMirroredPlace(placeId: string): MirroredPlace | null | undefined {
  return useLiveQuery(async () => {
    const row = await db.places.get(placeId)
    if (row === undefined) return null
    const parsed = parseRack(row.data.equipment)
    const seen = new Map<string, number>()
    for (const entry of parsed) seen.set(identityOf(entry), (seen.get(identityOf(entry)) ?? 0) + 1)
    const isDuplicate = (entry: RackEntry) => (seen.get(identityOf(entry)) ?? 0) > 1
    return {
      name: String(row.data.name),
      entries: parsed.filter((entry) => !isDuplicate(entry)),
      duplicates: [...new Map(parsed.filter(isDuplicate).map((entry) => [identityOf(entry), { kind: entry.kind, unit: unitOf(entry) }])).values()],
      unread: unreadKinds(row.data.equipment),
      version: row.version,
    }
  }, [placeId])
}

type Loaded = { baseline: string[]; duplicates: MirroredPlace['duplicates']; unread: string[] }

function RackEditorScreen({ placeId }: { placeId: string }) {
  const navigate = useNavigate()
  const mirrored = useMirroredPlace(placeId)

  const [entries, setEntries] = useState<RackEntry[]>([])
  // What the place held when it was loaded; removal of a native entry is judged against this.
  const [loaded, setLoaded] = useState<Loaded>({ baseline: [], duplicates: [], unread: [] })
  const [removals, setRemovals] = useState<NativeRemoval[]>([])
  // A new entry choosing its unit (kg preselected) before it exists.
  const [draft, setDraft] = useState<{ kind: string; unit: WeightUnit } | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [saving, setSaving] = useState(false)

  // Populate from the mirror exactly once, the same guard ExerciseEditorPage uses and for the same
  // reason: the live query re-emits on any later change to this row (a background pull is enough),
  // and re-running the populate step would overwrite an edit already in progress.
  const initialised = useRef(false)
  const basedOnVersion = useRef<number | null>(null)

  useEffect(() => {
    if (!mirrored || initialised.current) return
    initialised.current = true
    setEntries(mirrored.entries)
    setLoaded({
      baseline: mirrored.entries.filter(isNative).map(identityOf),
      duplicates: mirrored.duplicates,
      unread: mirrored.unread,
    })
    basedOnVersion.current = mirrored.version
  }, [mirrored])

  const updateEntry = (id: string, next: RackEntry) =>
    setEntries((current) => current.map((entry) => (identityOf(entry) === id ? next : entry)))

  const removeEntry = (entry: RackEntry) => {
    const id = identityOf(entry)
    setEntries((current) => current.filter((other) => identityOf(other) !== id))
    // A legacy entry is removed by omission, as before; a native one only by an explicit removal of
    // something the place already held. One added in this session was never there to remove.
    if (isNative(entry) && loaded.baseline.includes(id)) {
      setRemovals((current) => [...current, { kind: entry.kind, unit: entry.unit }])
    }
  }

  const addEntry = ({ kind, unit }: { kind: string; unit: WeightUnit }) => {
    setEntries((current) => [...current, newEntryFor(kind, unit)])
    // Adding back what was just removed cancels that removal.
    setRemovals((current) => current.filter((removal) => identityOf(removal) !== `${kind}|${unit}`))
    setDraft(null)
  }

  const save = async () => {
    if (basedOnVersion.current === null) {
      setError('This place is not on this device.')
      return
    }
    // Every draft error is told before anything is queued; the cards already mark the fields.
    if (entries.some((entry) => Object.keys(validateEntry(entry)).length > 0)) {
      setError('Fix the marked fields before saving.')
      return
    }
    setSaving(true)
    setError(null)
    // MINOR 4 — removing every entry must not leave the place stuck showing "Equipment described"
    // forever with nothing to point at: an empty save goes back to INFERRED, the same mode a place
    // starts in, rather than asserting DESCRIBED over zero entries with no control to undo it.
    // (The writer decides the stored mode from the merged document; this is only the request.)
    const mode = entries.length === 0 ? 'INFERRED' : 'DESCRIBED'
    try {
      await describePlace(db, placeId, mode, entries.map((entry) => ({
        ...entry, implementCount: implementCountFor(entry.kind) ?? entry.implementCount,
      })), new Date().toISOString(), basedOnVersion.current,
      removals.filter((removal) => !entries.some((entry) => identityOf(entry) === identityOf(removal))))
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : 'The rack could not be saved.')
      setSaving(false)
      return
    }
    setSaving(false)
    void navigate('/settings/places')
  }

  if (mirrored === undefined) return <Skeleton label="Loading" rows={3} />
  if (mirrored === null) {
    return (
      <main className="p-4">
        <p>This place is not on this device.</p>
        <Link to="/settings/places" className="underline">Back to places</Link>
      </main>
    )
  }

  // A kind is taken if the place holds it in EITHER unit, readable or not: an unread entry still
  // counts, so "Add" can never build the kg/lb pair (or a second, hidden copy) itself.
  const held = new Set([...entries.map((entry) => entry.kind), ...loaded.duplicates.map((d) => d.kind), ...loaded.unread])
  const pairedKinds = [...held].filter((kind) => new Set(entries.filter((entry) => entry.kind === kind).map(unitOf)).size > 1)

  return (
    <main className="flex flex-col gap-4 pb-[calc(88px+env(safe-area-inset-bottom))]">
      <header className="px-5 pt-4">
        <Link to="/settings/places" className={`${TOUCH_MIN_CLASS} inline-flex items-center text-sm text-ink-dim`}><span aria-hidden="true" className="mr-2">‹</span>Places</Link>
        <h1 className="text-2xl font-semibold text-ink">{mirrored.name}</h1>
        <p className="mt-1 text-xs text-ink-dim">Describe only what's limited. Anything not listed counts as a full rack.</p>
      </header>

      {error !== null && (
        <p role="alert" className="px-5 text-sm text-warn">{error}</p>
      )}

      {pairedKinds.map((kind) => (
        <div key={kind} role="status" className="mx-5 grid gap-1 border border-warn p-3 text-sm text-ink">
          <b>{`Two ${pairName(kind)} here`}</b>
          <p>{`Weight suggestions for ${kind === 'BARBELL' ? 'barbell' : kind.endsWith('DUMBBELL') ? 'dumbbell' : kindName(kind).toLowerCase()} lifts are off until one is removed. Remove the one you don't use.`}</p>
        </div>
      ))}

      {entries.length === 0 && loaded.duplicates.length === 0 && (
        <p className="px-5 text-sm text-ink-dim">
          No equipment described yet. Reprise just assumes a full rack until you add some.
        </p>
      )}

      {entries.map((entry) => {
        const id = identityOf(entry)
        const unit = unitOf(entry)
        return (
          // Keyed on kind and unit: unique by construction (Add refuses a kind the place holds in
          // either unit, and identities stored twice are not editable), so removing an earlier entry
          // never remounts the editors after it and discards their half-typed drafts.
          <section key={id} aria-label={`${kindName(entry.kind)}, ${UNIT_NAMES[unit]}`} className="flex flex-col gap-4 border-y border-line bg-surface px-5 py-4">
            <div className="flex items-center justify-between">
              <div className="flex items-center gap-2">
                <h2 className="text-lg font-semibold text-ink">{kindName(entry.kind)}</h2>
                <UnitTag unit={unit} />
              </div>
              <Button variant="ghost" onClick={() => removeEntry(entry)} aria-label={`Remove ${kindName(entry.kind)} (${unit})`}>
                Remove
              </Button>
            </div>
            <RackEditor entry={entry} onChange={(next) => updateEntry(id, next)} />
          </section>
        )
      })}

      {loaded.duplicates.map(({ kind, unit }) => (
        <section key={`${kind}|${unit}`} aria-label={`${kindName(kind)}, ${UNIT_NAMES[unit]}`} className="flex flex-col gap-2 border-y border-line bg-surface px-5 py-4">
          <div className="flex items-center gap-2">
            <h2 className="text-lg font-semibold text-ink">{kindName(kind)}</h2>
            <UnitTag unit={unit} />
          </div>
          <p role="status" className="text-sm text-ink-dim">
            {`${kindName(kind)} (${unit}) is listed more than once, so it cannot be edited here. The other equipment can still be changed.`}
          </p>
        </section>
      ))}

      {draft !== null && (
        <div className="mx-5 grid gap-3 border border-dashed border-line-strong bg-surface p-3">
          <span className="text-xs font-semibold uppercase tracking-wider text-ink-dim">{`New · ${kindName(draft.kind).toLowerCase()}`}</span>
          <span className="text-sm text-ink-dim">Which unit is printed on them?</span>
          <div role="group" aria-label={`Unit for ${kindName(draft.kind).toLowerCase()}`} className="grid grid-cols-2 rounded-control border border-line-strong">
            {(['kg', 'lb'] as const).map((unit) => (
              <button
                key={unit}
                type="button"
                aria-pressed={draft.unit === unit}
                onClick={() => setDraft({ ...draft, unit })}
                className={`${TOUCH_MIN_CLASS} border-l border-line border-b-2 text-sm font-semibold first:border-l-0 ${
                  draft.unit === unit ? 'border-b-accent bg-accent-tint text-ink' : 'border-b-transparent text-ink-dim'
                }`}
              >
                {unit}
              </button>
            ))}
          </div>
          <Button variant="secondary" onClick={() => addEntry(draft)}>{`Continue in ${draft.unit}`}</Button>
        </div>
      )}

      <div className="grid gap-3 px-5 pb-2">
        {KNOWN_KINDS.filter((kind) => !held.has(kind) && draft?.kind !== kind).map((kind) => (
          <Button key={kind} variant="ghost" onClick={() => setDraft({ kind, unit: 'kg' })} className="min-h-13 border border-dashed border-ink-mute">
            + Add {kindName(kind).toLowerCase()}
          </Button>
        ))}
      </div>

      <footer className="fixed inset-x-0 bottom-0 z-10 flex gap-2 border-t border-line bg-surface px-5 pt-3 pb-[calc(12px+env(safe-area-inset-bottom))]">
        <Button variant="ghost" onClick={() => void navigate('/settings/places')} disabled={saving}>Cancel</Button>
        <Button variant="primary" size="lg" onClick={() => void save()} disabled={saving} className="flex-1">
          {saving ? 'Saving…' : 'Save equipment'}
        </Button>
      </footer>
    </main>
  )
}

/** The block's unit, fixed once the entry exists: a tag, never a control. */
function UnitTag({ unit }: { unit: WeightUnit }) {
  return <span className="border border-line-strong px-1.5 font-condensed text-xs font-semibold tracking-wider text-ink-dim">{unit.toUpperCase()}</span>
}

export default function RackEditorPage() {
  const { placeId } = useParams()
  if (placeId === undefined) {
    return (
      <main className="p-4">
        <p>This place is not on this device.</p>
        <Link to="/settings/places" className="underline">Back to places</Link>
      </main>
    )
  }
  // Keyed on placeId, matching ExerciseEditorPage: moving between two rack-editor links remounts
  // rather than reusing the instance, so the one-shot `initialised` guard is per-place.
  return <RackEditorScreen key={placeId} placeId={placeId} />
}
