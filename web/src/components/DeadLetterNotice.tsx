import { useState } from 'react'
import { useLiveQuery } from 'dexie-react-hooks'
import { db, type DeadLetter } from '../db/schema'

/**
 * `'UNKNOWN'` is handled here rather than left to fall through the lookup: a pulled change whose
 * shape matched no known type has no entity noun, and rendering a blank where a noun belongs reads
 * as a rendering bug rather than as the honest answer it is.
 */
const ENTITY_NOUNS: Record<DeadLetter['entityType'], string> = {
  ROUTINE: 'Routine',
  WORKOUT_SESSION: 'Workout session',
  PLACE: 'Place',
  SYMPTOM_ENTRY: 'Symptom',
  SYMPTOM_ISSUE: 'Symptom issue',
  UNKNOWN: 'A change the app did not recognise',
}

/**
 * The changes the server refused for good.
 *
 * These were written to `deadLetters` and read by nothing, while `OfflineIndicator` counts only the
 * outbox — so a permanently refused mutation dropped the pending count to zero and the indicator
 * hid itself. The app affirmatively reported everything synced while the user's work existed on
 * that device alone. This component is what makes the record visible; without it the write is
 * bookkeeping for nobody.
 */
export default function DeadLetterNotice() {
  const letters = useLiveQuery(() => db.deadLetters.toArray(), [])
  const [dismissError, setDismissError] = useState<string | null>(null)

  // `undefined` means the read has not resolved. It is not an empty result, and it must not be
  // rendered as one: "nothing was lost" is a claim, and it is not known yet.
  if (letters === undefined) return null
  if (letters.length === 0) return null

  // A dismissal that failed silently looks exactly like one that worked, and this entry is the
  // only remaining record that the change was never saved.
  const dismiss = async (id: number | undefined) => {
    setDismissError(null)
    if (id === undefined) return
    try {
      await db.deadLetters.delete(id)
    } catch {
      setDismissError('Could not dismiss this. Try again.')
    }
  }

  // Two directions, and one heading cannot be true of both. An outbound entry is the user's own
  // work that never reached the server; an inbound one is a change the server holds and this
  // device could not read. Telling a user their seeded places are "only on this device" and
  // "cannot be re-created" — which is what one shared heading did in production — inverts every
  // clause and invites them to hoard a row that costs nothing to discard.
  const inbound = letters.filter((entry) => entry.entityType === 'UNKNOWN')
  const outbound = letters.filter((entry) => entry.entityType !== 'UNKNOWN')

  const entries = (group: DeadLetter[], discardLabel: string) => (
    <ul className="mt-2 space-y-2">
      {group.map((entry, index) => (
        <li key={entry.id ?? index} className="border-t border-line pt-2">
          <p className="font-medium">{ENTITY_NOUNS[entry.entityType]}</p>
          <p>{entry.detail}</p>
          <button
            onClick={() => void dismiss(entry.id)}
            className="mt-1 rounded border border-warn px-3 py-1"
          >
            {discardLabel}
          </button>
        </li>
      ))}
    </ul>
  )

  return (
    <aside role="alert" className="border-b border-line bg-raise p-3 text-sm">
      {dismissError && <p className="mb-1 font-medium text-warn">{dismissError}</p>}

      {outbound.length > 0 && (
        <section>
          <p className="font-medium">
            {outbound.length} change{outbound.length === 1 ? '' : 's'} could not be saved to the
            server.
          </p>
          <p>They are only on this device, and they will not be sent again.</p>
          {/*
            Said plainly because the next control destroys it. A dead letter records what happened
            and the refused copy as text; it does not carry the payload as data, so there is nothing
            here the app could rebuild a row from — offering a "re-create" button would produce an
            empty row and call it the user's work. Widening `DeadLetter` to carry the payload is the
            fix, and it is filed rather than done here.
          */}
          <p>
            Copy anything you need from these first: Reprise cannot re-create them for you, and
            discarding one removes the last record of it.
          </p>
          {entries(outbound, 'Discard permanently — this change will not be saved or retried')}
        </section>
      )}

      {inbound.length > 0 && (
        <section className={outbound.length > 0 ? 'mt-3 border-t border-line pt-3' : undefined}>
          <p className="font-medium">
            {inbound.length} change{inbound.length === 1 ? '' : 's'} could not be read on this
            device.
          </p>
          {/*
            The opposite reassurance to the one above, and it has to be said as plainly: these came
            *from* the server, so the authoritative copy is still there. Nothing needs copying, and
            discarding costs nothing.
          */}
          <p>
            They are still on the server — this is a record that they did not appear here, not the
            only copy of them. Nothing needs copying down.
          </p>
          {entries(inbound, 'Dismiss — the server still has this change')}
        </section>
      )}
    </aside>
  )
}
