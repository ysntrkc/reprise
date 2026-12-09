import { useState } from 'react'
import { useLiveQuery } from 'dexie-react-hooks'
import { db, type ConflictRecord } from '../db/schema'
import { resolveConflict } from '../features/sync/resolve'
import { describeRack } from '../features/equipment/summary'
import { parseRack, unitOf } from '../features/equipment/model'
import { kindName } from '../features/equipment/kinds'
import { summariseIssue, summariseSymptom } from '../features/symptom/summary'

const ENTITY_NOUNS: Record<ConflictRecord['entityType'], string> = {
  ROUTINE: 'routine',
  WORKOUT_SESSION: 'workout session',
  PLACE: 'place',
  SYMPTOM_ENTRY: 'symptom',
  SYMPTOM_ISSUE: 'symptom issue',
}

function describe(type: ConflictRecord['entityType'], payload: unknown): string {
  if (type === 'SYMPTOM_ENTRY') return summariseSymptom(payload)
  if (type === 'SYMPTOM_ISSUE') return summariseIssue(payload)
  if (payload && typeof payload === 'object' && 'name' in payload) {
    return String(payload.name)
  }
  return JSON.stringify(payload)
}

/** `Barbell (lb): 45 lb bar · 5 plate sizes` — the unit is part of the entry's identity, so it is always said. */
function rackFacts(payload: unknown): string[] | null {
  if (!payload || typeof payload !== 'object' || !('equipment' in payload)) return null
  const entries = parseRack(payload.equipment)
  const facts = entries.map((entry) => `${kindName(entry.kind)} (${unitOf(entry)}): ${describeRack(entry).detail}`)
  // Unreadable entries are carried as stored; say they exist rather than show a rack that looks smaller.
  const unread = (Array.isArray(payload.equipment) ? payload.equipment.length : 0) - entries.length
  return unread > 0 ? [...facts, `${unread} ${unread === 1 ? 'entry' : 'entries'} this app cannot read ${unread === 1 ? 'is' : 'are'} kept as stored`] : facts
}

/** The native `(kind, unit)` keys a queued place write explicitly removes. Never in the mirror. */
function removals(payload: unknown): string[] {
  const list = payload && typeof payload === 'object' && 'removeNativeEquipment' in payload
    ? payload.removeNativeEquipment
    : null
  if (!Array.isArray(list)) return []
  return (list as unknown[]).flatMap((item) => {
    const r = item as { kind?: string; unit?: string } | null
    return r && typeof r === 'object' && typeof r.kind === 'string' && typeof r.unit === 'string'
      ? [`${kindName(r.kind)} (${r.unit})`]
      : []
  })
}

function RackFacts({ label, payload }: { label: string; payload: unknown }) {
  const facts = rackFacts(payload)
  if (facts === null) return null
  return facts.length === 0 ? (
    <p className="ml-3">{label}: no rack described</p>
  ) : (
    <ul aria-label={label} className="ml-3 list-disc pl-4">
      {facts.map((fact, index) => <li key={`${fact}-${index}`}>{fact}</li>)}
    </ul>
  )
}

type Choice = { label: string; choice: 'local' | 'server' }

type Wording = {
  headline: string
  showLocal: boolean
  showServer: boolean
  choices: Choice[]
}

/**
 * What this conflict actually is, said in the user's terms.
 *
 * `operation` is the field that decides it, and it was ignored here until now: a refused DELETE
 * rendered "Yours: null" beside "Keep mine", describing an edit the user never made and offering to
 * restore a payload that does not exist. `reason` decides the rest — a `DELETED` conflict is not a
 * disagreement between two copies, it is a row that is gone, and keeping your own copy of it means
 * a second row rather than a restored one. The label has to say so.
 */
function wordingFor(conflict: ConflictRecord, noun: string): Wording {
  const deleted = conflict.reason === 'DELETED'

  if (conflict.operation === 'DELETE') {
    // Both sides deleted it: every answer ends with the row gone, so a second button would be a
    // false choice.
    if (deleted) {
      return {
        headline: `You deleted this ${noun}, and it was already deleted somewhere else.`,
        showLocal: false,
        showServer: false,
        choices: [{ label: 'Accept the deletion', choice: 'server' }],
      }
    }
    return {
      headline: `You deleted this ${noun}, and it changed on the server since.`,
      showLocal: false,
      showServer: true,
      choices: [
        { label: 'Delete it anyway', choice: 'local' },
        { label: "Keep the server's copy", choice: 'server' },
      ],
    }
  }

  if (deleted) {
    return {
      headline: `This ${noun} was deleted somewhere else while you were editing it.`,
      showLocal: true,
      // The server's copy is a tombstone. Showing it as "on the server" would offer the user a
      // copy they cannot choose.
      showServer: false,
      choices: [
        { label: `Keep mine as a new ${noun}`, choice: 'local' },
        { label: 'Accept the deletion', choice: 'server' },
      ],
    }
  }

  if (conflict.reason === 'REOPEN_WINDOW_CLOSED') {
    return {
      headline: `This ${noun} was completed more than 48 hours before it was reopened, so the server kept it completed.`,
      showLocal: false,
      showServer: false,
      // No plain "Keep mine": the server would refuse the same reopen again.
      choices: [
        { label: 'Keep my changes, left completed', choice: 'local' },
        { label: 'Keep the server copy', choice: 'server' },
      ],
    }
  }

  return {
    headline: `This ${noun} changed in two places.`,
    showLocal: true,
    showServer: true,
    choices: [
      { label: 'Keep mine', choice: 'local' },
      { label: 'Keep theirs', choice: 'server' },
    ],
  }
}

export default function ConflictBanner() {
  // One query for the conflict and its queue entry: two chained queries let the second one answer
  // for the previous conflict, which rendered and guarded the refused payload over a newer edit.
  const state = useLiveQuery(async () => {
    const conflicts = await db.conflicts.toArray()
    const first = conflicts[0]
    const pending = first ? await db.outbox.get([first.entityType, first.entityId]) : undefined
    return { conflicts, pending: pending ?? null }
  }, [])
  const conflicts = state?.conflicts
  const conflict = conflicts?.[0]
  // Hooks run before any early return, so this stays declared even on the render where there is
  // nothing to show yet.
  const [resolveError, setResolveError] = useState<string | null>(null)
  if (!conflict || state === undefined) return null

  const pending = state.pending
  const key: [typeof conflict.entityType, string] = [conflict.entityType, conflict.entityId]
  const noun = ENTITY_NOUNS[conflict.entityType]
  const moreWaiting = (conflicts?.length ?? 0) - 1
  const localPayload = pending ? pending.payload ?? null : conflict.localPayload
  const place = conflict.entityType === 'PLACE'
  const removed = place ? removals(localPayload) : []
  const wording = wordingFor(
    conflict.reason === 'REOPEN_WINDOW_CLOSED'
      ? conflict
      : { ...conflict, operation: pending?.operation ?? conflict.operation },
    noun,
  )
  // Only a reason whose answers are expressed as a version is stuck without one. A DELETED
  // conflict is settled by deleting the row or re-creating it at `baseVersion: null`, so offering
  // "keep for review" there would dead-letter a conflict the user could actually settle —
  // `resolveConflict` makes the same distinction, and these two must not drift apart.
  const unresolvable = conflict.reason !== 'DELETED' && conflict.serverVersion === null

  // A discarded rejection here would look identical to success — this is a decision about which
  // copy of the user's training history survives, and silence is the one outcome that must never
  // happen. Clearing the error at the start of each attempt means a retry that succeeds does not
  // leave a stale message behind.
  const resolve = async (choice: 'local' | 'server') => {
    setResolveError(null)
    try {
      await resolveConflict(db, key, choice, new Date().toISOString(), {
        raisedAt: conflict.raisedAt,
        pendingClientUpdatedAt: pending?.clientUpdatedAt ?? null,
      })
    } catch {
      setResolveError('Could not save your choice. Try again.')
    }
  }

  return (
    <aside className="border-b border-line bg-raise p-3 text-sm">
      <p className="font-medium">{wording.headline}</p>
      {wording.showLocal && <p>Yours: {describe(conflict.entityType, localPayload)}</p>}
      {wording.showLocal && place && <RackFacts label="Your rack" payload={localPayload} />}
      {wording.showLocal && place && removed.length > 0 && <p className="font-medium">Removes: {removed.join(', ')}</p>}
      {wording.showServer && (
        <p>On the server: {describe(conflict.entityType, conflict.serverPayload)}</p>
      )}
      {wording.showServer && place && <RackFacts label="Server rack" payload={conflict.serverPayload} />}
      {resolveError && (
        <p role="alert" className="mt-1 font-medium text-warn">
          {resolveError}
        </p>
      )}
      {unresolvable ? (
        <>
          <p className="mt-1 text-warn">
            The server's answer was incomplete, so this change has been kept for review rather than
            applied.
          </p>
          <div className="mt-2 flex gap-2">
            <button onClick={() => void resolve('local')} className="rounded border px-3 py-1">
              Keep for review
            </button>
          </div>
        </>
      ) : (
        <div className="mt-2 flex gap-2">
          {wording.choices.map((option) => (
            <button
              key={option.label}
              onClick={() => void resolve(option.choice)}
              className="rounded border px-3 py-1"
            >
              {option.label}
            </button>
          ))}
        </div>
      )}
      {moreWaiting > 0 && (
        <p className="mt-1 text-xs text-warn">
          {moreWaiting} more conflict{moreWaiting === 1 ? '' : 's'} waiting
        </p>
      )}
    </aside>
  )
}
