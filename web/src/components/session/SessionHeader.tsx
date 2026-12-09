import { useEffect, useRef, useState } from 'react'
import { TOUCH_MIN_CLASS } from '../ui/touch'
import PlacePicker from '../../features/place/PlacePicker'
import SessionClock from './SessionClock'
import type { DraftUpdate, SessionDraft } from '../../features/session/types'

type SessionHeaderProps = {
  draft: SessionDraft
  readOnly: boolean
  onChange: (update: DraftUpdate) => void
}

export default function SessionHeader({ draft, readOnly, onChange }: SessionHeaderProps) {
  // Typing lives in local state; the page's write is async and would otherwise make the caret jump.
  const [note, setNote] = useState(draft.note ?? '')
  const sentNotes = useRef<string[]>([])
  const previousNote = useRef(draft.note ?? '')
  useEffect(() => {
    const incoming = draft.note ?? ''
    if (incoming === previousNote.current) return
    previousNote.current = incoming
    const echoedIndex = sentNotes.current.indexOf(incoming)
    if (echoedIndex >= 0) {
      sentNotes.current.splice(0, echoedIndex + 1)
    } else {
      sentNotes.current = []
      setNote(incoming)
    }
  }, [draft.note])
  return (
    <header className="flex flex-wrap items-end gap-3 text-ink-dim">
      <label className="flex flex-col text-sm">
        <span className="text-ink-dim">Date</span>
        <input
          type="date"
          aria-label="Date"
          disabled={readOnly}
          value={draft.performedOn}
          onChange={(event) => {
            const performedOn = event.target.value
            onChange((latest) => ({ ...latest, performedOn }))
          }}
          className={`${TOUCH_MIN_CLASS} border-0 bg-transparent text-sm text-ink-dim`}
        />
      </label>

      <PlacePicker
        label="Place"
        quiet
        value={draft.placeId}
        onChange={(value) => onChange((latest) => ({ ...latest, placeId: value }))}
        allowEmpty
        emptyOptionLabel="No place"
        disabled={readOnly}
      />

      <SessionClock status={draft.status} startedAt={draft.startedAt} />

      <label className="flex w-full flex-col text-sm">
        <span className="text-ink-dim">Session note</span>
        <textarea
          aria-label="Session note"
          rows={2}
          disabled={readOnly}
          value={note}
          onChange={(event) => {
            const text = event.currentTarget.value
            setNote(text)
            sentNotes.current.push(text)
            onChange((latest) => ({ ...latest, note: text === '' ? null : text }))
          }}
          className="w-full border border-line-strong bg-transparent p-3 text-base text-ink disabled:text-ink-dim"
        />
      </label>
    </header>
  )
}
