import { useWeightUnit } from '../features/units/UnitProvider'
import { formatWeight, toDisplay, type WeightUnit } from '../features/units/units'
import { useMemo, useState, type FormEvent } from 'react'
import { useLiveQuery } from 'dexie-react-hooks'
import { Link } from 'react-router'
import Button from '../components/ui/Button'
import Field from '../components/ui/Field'
import EmptyState from '../components/ui/EmptyState'
import Skeleton from '../components/ui/Skeleton'
import { TOUCH_MIN_CLASS } from '../components/ui/touch'
import { db, type MirroredRow } from '../db/schema'
import { parseExercise } from '../features/exercise/catalogue'
import { describeRack, summariseByKind, type KindSummary } from '../features/equipment/summary'
import type { Place } from '../features/place/types'
import { usePlaces } from '../features/place/usePlaces'
import { archivePlace, createPlace, unarchivePlace } from '../features/place/writes'

/**
 * The two equipment kinds screen 08 actually draws (Task 14 addendum R28). Not the whole
 * free-exercise-db facet list — that would render a wall of "no cable seen"/"no sled seen" panels
 * for equipment nobody in this app trains today.
 */
const LEARNED_KINDS: string[] = ['barbell', 'dumbbell']

/**
 * `summariseByKind`'s `kindOf` argument (Task 14 addendum R28): a lookup from a mirrored exercise's
 * id to its free-exercise-db `equipment` string, built through `parseExercise` — never a cast on
 * the mirrored row.
 */
function buildKindOf(exerciseRows: MirroredRow[]): (exerciseId: string) => string | null {
  const byId = new Map<string, string | null>()
  for (const row of exerciseRows) {
    const parsed = parseExercise(row)
    if (parsed != null) byId.set(parsed.id, parsed.equipment)
  }
  return (exerciseId: string) => byId.get(exerciseId) ?? null
}

/**
 * One kind's line in the learned panel. Screen 08's own copy names two shapes explicitly: an
 * observed kind renders its smallest jump ("2 kg dumbbell jumps"), and a kind with no evidence at
 * all NAMES the absence ("no barbell seen") rather than omitting it — see `summary.ts`'s own
 * javadoc on why `seen: false` exists.
 *
 * Fix round 1, item 2: `summariseByKind` has no session floor, so a kind's very first-ever session
 * already reaches `seen: true` with `smallestJumpKg: null` and `rangeKg: [w, w]` — a single
 * observed weight, not a degenerate one-point range. That case renders as a plain weight ("10 kg
 * dumbbells"); only two or more distinct weights with no computable jump would fall through to an
 * actual range, which real data cannot currently produce (a jump always exists once there are two
 * or more distinct weights) but the branch stays for type safety against `rangeKg`'s nullable pair.
 */
function formatKindSummary(summary: KindSummary, unit: WeightUnit): string {
  const kind = summary.kind.charAt(0).toUpperCase() + summary.kind.slice(1)
  if (!summary.seen) return `No ${summary.kind} seen`
  if (summary.smallestJumpKg != null) return `${formatWeight(summary.smallestJumpKg, unit)} ${kind} jumps`
  const range = summary.rangeKg
  if (range == null) return `${kind} seen`
  const [min, max] = range
  return min === max ? `${formatWeight(min, unit)} ${kind}s` : `${toDisplay(min, unit)} – ${formatWeight(max, unit)} ${kind}s`
}

/**
 * `CreatePlaceRequest`/`UpdatePlaceRequest` both bound `name` at `@NotBlank @Size(max = 60)`, and
 * `PlaceSyncHandler.bind` turns a violation into `MALFORMED` — permanent, so it dead-letters
 * rather than retrying. A 61-character gym name typed offline would be unrecoverable through the
 * queue without this client-side bound. `session/writes.ts:20-26` states the same reasoning for
 * its own path.
 */
export const MAX_PLACE_NAME_LENGTH = 60

type LearnedPanelProps = {
  place: Place
  sessionRows: MirroredRow[]
  kindOf: (exerciseId: string) => string | null
}

/**
 * Signal's facts panel. A `DESCRIBED` place already has a rack on file, so there is nothing
 * to infer — it shows that description and offers the edit route Task 13 built. Every other place
 * is still `INFERRED`, so it shows what `summariseByKind` has learned instead.
 *
 * The enclosing Edit/Describe row link renders for both branches (with a different label): that is what turns
 * every place row into one that needs a router host, not just the described ones.
 */
function LearnedPanel({ place, sessionRows, kindOf }: LearnedPanelProps) {
  const unit = useWeightUnit()
  if (place.mode === 'DESCRIBED') {
    return (
      <span className="grid gap-0.5 text-[13px] leading-[18px] text-ink-dim">
        {place.equipment.map((entry, index) => {
          const facts = describeRack(entry, unit)
          return (
            <span key={index}>
              <span className="text-ink">{facts.kind}</span>
              {' · '}{facts.detail}{' · '}
              <span className="font-condensed text-[15px] font-semibold tabular-nums text-ink">{facts.weights}</span>
            </span>
          )
        })}
      </span>
    )
  }

  const { kinds, sessions } = summariseByKind(sessionRows, place.id, kindOf, LEARNED_KINDS)
  return (
    <span className="grid gap-0.5 text-[13px] leading-[18px] text-ink-dim">
      {kinds.map((summary) => <span key={summary.kind}>{formatKindSummary(summary, unit)}</span>)}
      <span>Learned from <span className="font-condensed text-[15px] font-semibold tabular-nums text-ink">{sessions}</span>{` session${sessions === 1 ? '' : 's'}`}</span>
    </span>
  )
}

type PlaceRowProps = {
  place: Place
  actionLabel: string
  onAction: (place: Place) => void
  sessionRows: MirroredRow[]
  kindOf: (exerciseId: string) => string | null
}

/** One row, active or archived — the two lists differ only in which action they offer. */
function PlaceRow({ place, actionLabel, onAction, sessionRows, kindOf }: PlaceRowProps) {
  const described = place.mode === 'DESCRIBED'
  return (
    <li className="flex items-stretch border-b border-line bg-surface">
      <Link
        to={`/settings/places/${place.id}/equipment`}
        aria-label={`${described ? 'Edit' : 'Describe'} equipment at ${place.name}`}
        className={`${TOUCH_MIN_CLASS} grid min-w-0 flex-1 gap-1 py-3 pl-5 pr-2 text-left`}
      >
        <span className={`flex flex-wrap items-center gap-2 text-base font-semibold leading-5 ${place.archived ? 'text-ink-dim' : 'text-ink'}`}>
          {place.name}
          <span className={`rounded-control border px-1.5 font-condensed text-[11px] font-semibold uppercase leading-4 tracking-[0.08em] ${described ? 'border-ink-dim text-ink' : 'border-line-strong text-ink-dim'}`}>
            {described ? 'Described' : 'Learned'}
          </span>
        </span>
        <LearnedPanel place={place} sessionRows={sessionRows} kindOf={kindOf} />
        <span className="text-[13px] font-semibold leading-[18px] text-ink">
          {described ? 'Edit equipment' : 'Describe equipment'} <span aria-hidden="true">›</span>
        </span>
      </Link>
      <span className="flex items-center pr-3">
        <Button
          variant="secondary"
          onClick={() => onAction(place)}
          aria-label={`${actionLabel} ${place.name}`}
        >
          {actionLabel}
        </Button>
      </span>
    </li>
  )
}

/**
 * RULING 1 (Task 12 brief, decided by the user 2026-09-08): archiving is reversible, and this
 * screen shows archived places behind a toggle rather than removing them from view entirely — the
 * server has always supported un-archiving; before this screen, nothing in the client reached it.
 *
 * The archived section is a native `<details>`, not conditionally-rendered React state: its
 * content stays mounted in the document while collapsed (only its visual disclosure is closed),
 * which is what the brief's RULING 1 asks for literally — "`Old Gym` is now in the document,
 * inside the collapsed section" — and it comes with keyboard and click toggling for free.
 */
// R10: Archive acts immediately; Bring back reverses it. R11: renaming stays out of this screen.
export default function PlacesPage() {
  const places = usePlaces(true)
  // Full-table scans, matching `useRack.ts`'s own comment on why this is acceptable here: a
  // handful of places on one settings screen, not fifteen `SetRow`s on a session screen.
  const sessionRows = useLiveQuery(() => db.workoutSessions.toArray(), [])
  const exerciseRows = useLiveQuery(() => db.exercises.toArray(), [])
  const [name, setName] = useState('')
  const [actionError, setActionError] = useState<string | null>(null)

  const kindOf = useMemo(() => buildKindOf(exerciseRows ?? []), [exerciseRows])

  if (places === undefined) return <Skeleton label="Loading places" rows={3} />

  const active = places.filter((place) => !place.archived)
  const archived = places.filter((place) => place.archived)
  const trimmed = name.trim()
  // A warning, never a block: `V16__create_places.sql`'s own comment is the authority — a unique
  // index on a syncable table would turn two devices creating "Gym" offline into a dead-lettered
  // push, and the user may genuinely have two gyms with the same name.
  const isDuplicate =
    trimmed.length > 0 && places.some((place) => place.name.toLowerCase() === trimmed.toLowerCase())

  const onArchive = (place: Place) => {
    setActionError(null)
    archivePlace(db, place.id, new Date().toISOString(), place.version).catch(() => {
      setActionError(`Could not archive ${place.name}. Try again.`)
    })
  }

  const onUnarchive = (place: Place) => {
    setActionError(null)
    unarchivePlace(db, place.id, new Date().toISOString(), place.version).catch(() => {
      setActionError(`Could not unarchive ${place.name}. Try again.`)
    })
  }

  const onSubmit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (trimmed.length === 0) return
    setActionError(null)
    createPlace(db, trimmed, new Date().toISOString())
      .then(() => setName(''))
      .catch(() => setActionError('Could not add the place. Try again.'))
  }

  return (
    <div className="py-4">
      <h1 className="px-5 pb-4 text-xl font-semibold text-ink">Places</h1>

      {actionError !== null && (
        <p role="alert" className="mb-2 px-5 text-sm text-warn">
          {actionError}
        </p>
      )}

      {active.length === 0 ? (
        <div className="mx-5"><EmptyState title="No places yet." /></div>
      ) : (
        <ul className="border-t border-line">
          {active.map((place) => (
            <PlaceRow
              key={place.id}
              place={place}
              actionLabel="Archive"
              onAction={onArchive}
              sessionRows={sessionRows ?? []}
              kindOf={kindOf}
            />
          ))}
        </ul>
      )}

      {archived.length > 0 && (
        <details className="group">
          <summary className={`${TOUCH_MIN_CLASS} flex cursor-pointer list-none items-center gap-1.5 px-5 text-[13px] font-semibold text-ink-dim [&::-webkit-details-marker]:hidden`}>
            <span aria-hidden="true" className="transition-transform group-open:rotate-90">›</span>
            {`Archived (${archived.length})`}
          </summary>
          <ul className="border-t border-line">
            {archived.map((place) => (
              <PlaceRow
                key={place.id}
                place={place}
                actionLabel="Bring back"
                onAction={onUnarchive}
                sessionRows={sessionRows ?? []}
                kindOf={kindOf}
              />
            ))}
          </ul>
        </details>
      )}

      <form onSubmit={onSubmit} className="grid gap-2 px-5 pb-6 pt-6">
        <Field label="Add a place">
          {({ id }) => (
            <>
              <div className="flex gap-2">
                <input
                  id={id}
                  aria-describedby={`${id}-counter`}
                  value={name}
                  placeholder="Gym name"
                  maxLength={MAX_PLACE_NAME_LENGTH}
                  onChange={(event) => setName(event.target.value)}
                  className={`${TOUCH_MIN_CLASS} min-w-0 flex-1 rounded-control border border-line-strong bg-surface px-3 text-ink`}
                />
                <Button type="submit" className="shrink-0">Add place</Button>
              </div>
              <span id={`${id}-counter`} aria-live="polite" className="text-right text-xs tabular-nums text-ink-dim">
                {`${name.length} / ${MAX_PLACE_NAME_LENGTH}`}
              </span>
            </>
          )}
        </Field>
        {isDuplicate && (
          <p className="text-xs text-warn">{`You already have a place named "${trimmed}".`}</p>
        )}
      </form>
    </div>
  )
}
