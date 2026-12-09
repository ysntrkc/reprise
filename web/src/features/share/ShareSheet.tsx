import { useId, useState, type RefObject } from 'react'
import { useLiveQuery } from 'dexie-react-hooks'
import { useQueryClient } from '@tanstack/react-query'
import { api } from '../../api/instance'
import { useOnline } from '../../api/online'
import { ProblemError } from '../../api/problem'
import { db } from '../../db/schema'
import { pendingFor } from '../../db/outbox'
import BottomSheet from '../../components/ui/BottomSheet'
import Button from '../../components/ui/Button'
import Field from '../../components/ui/Field'
import { TOUCH_MIN_CLASS } from '../../components/ui/touch'
import { createLink, revokeShare, sendByEmail, SHARE_NEEDS_CONNECTION, type OutgoingShare } from './api'
import { outgoingSharesKey, useOutgoingShares } from './queries'
import { absoluteShareUrl } from './shareLink'

type ShareSheetProps = {
  routineId: string
  returnFocus: RefObject<HTMLElement | null>
  onClose: () => void
}

function errorMessage(error: unknown): string {
  if (error instanceof ProblemError) return error.problem.status === 429
    ? 'Too many shares today. Try again tomorrow.' : error.problem.detail
  return error instanceof Error ? error.message : 'Sharing failed. Try again.'
}

function date(value: string | undefined): string {
  return value == null ? '' : new Date(value).toLocaleDateString('en-GB', { day: 'numeric', month: 'short' })
}

const STATUS = { PENDING: 'Active', ACCEPTED: 'Accepted', DECLINED: 'Declined', REVOKED: 'Revoked', EXPIRED: 'Expired' } as const
const caption = 'text-sm text-ink-dim'
const notice = 'border-l-2 border-line-strong bg-surface px-3 py-2 text-sm'

function Segments<T extends string | number | boolean>({ label, value, options, onChange, disabled }: {
  label: string
  value: T
  disabled: boolean
  options: readonly { value: T; label: string }[]
  onChange: (value: T) => void
}) {
  return <div role="group" aria-label={label} className="flex border-b border-line-strong">
    {options.map(option => <button key={String(option.value)} type="button" disabled={disabled} aria-pressed={value === option.value}
      onClick={() => onChange(option.value)}
      className={`${TOUCH_MIN_CLASS} flex-1 border-b-2 px-2 text-sm ${value === option.value ? 'border-ink text-ink' : 'border-transparent text-ink-dim'}`}>
      {option.label}
    </button>)}
  </div>
}

function LinkRow({ row, disabled, onRevoke }: { row: OutgoingShare; disabled: boolean; onRevoke: () => void }) {
  const count = row.acceptedCount ?? 0
  return <li className="flex items-start justify-between gap-3 border-b border-line py-3">
    <div>
      <b className="text-sm">{row.reusable ? 'Anyone with the link' : 'One person'}</b>
      <p className={caption}><span className="border border-line-strong px-1 text-xs uppercase tracking-wide">{row.status && STATUS[row.status]}</span>
        {' · '}<span>{count} {count === 1 ? 'acceptance' : 'acceptances'}</span></p>
      {row.status === 'EXPIRED' ? <p className={caption}>Expired {date(row.expiresAt)}</p> : <>
        {row.recipient?.displayName && <p className={caption}>{row.recipient.displayName}</p>}
        {/* The wire exposes creation and expiry, not the time a share was answered or revoked. */}
        <p className={caption}>Expires {date(row.expiresAt)} · created {date(row.createdAt)}</p>
      </>}
    </div>
    {row.status === 'PENDING' && row.id != null && <Button variant="secondary" disabled={disabled} onClick={onRevoke}>Revoke</Button>}
  </li>
}

export default function ShareSheet({ routineId, returnFocus, onClose }: ShareSheetProps) {
  const online = useOnline()
  const queryClient = useQueryClient()
  const outgoing = useOutgoingShares(routineId, api, online)
  const pending = useLiveQuery(() => pendingFor(db, 'ROUTINE', routineId), [routineId])
  const routine = useLiveQuery(() => db.routines.get(routineId), [routineId])
  const [mode, setMode] = useState<'email' | 'link'>('email')
  const [sharedSoFar, setSharedSoFar] = useState(false)
  const [email, setEmail] = useState('')
  const [sent, setSent] = useState(false)
  const [reusable, setReusable] = useState(false)
  const [days, setDays] = useState<1 | 7 | 30>(7)
  const [url, setUrl] = useState<string | null>(null)
  const [feedback, setFeedback] = useState<string | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const formId = useId()

  async function write(action: () => Promise<void>) {
    if (busy) return
    setBusy(true)
    setError(null)
    try {
      await action()
      await queryClient.invalidateQueries({ queryKey: outgoingSharesKey(routineId) })
    } catch (failure) {
      setError(errorMessage(failure))
    } finally {
      setBusy(false)
    }
  }

  async function copy() {
    try {
      await navigator.clipboard.writeText(url!)
      setFeedback('Copied')
    } catch {
      setFeedback('Select and copy it manually')
    }
  }

  async function share() {
    try {
      await navigator.share({ url: url! })
    } catch (failure) {
      if (!(failure instanceof DOMException && failure.name === 'AbortError')) setError(errorMessage(failure))
    }
  }

  const links = outgoing.data?.filter(row => row.kind === 'LINK') ?? []
  const emails = outgoing.data?.filter(row => row.kind === 'EMAIL' && (row.status === 'ACCEPTED' || row.status === 'DECLINED')) ?? []
  const title = sharedSoFar ? 'Shared so far' : `Share ${typeof routine?.data.name === 'string' ? routine.data.name : 'routine'}`
  const footer = sharedSoFar || (mode === 'link' && url != null) ? undefined : mode === 'email'
    ? <Button type="submit" form={formId} size="lg" className="w-full" disabled={busy || !online || email.trim() === ''}>Send</Button>
    : <Button size="lg" className="w-full" disabled={busy || !online} onClick={() => void write(async () => {
      const link = await createLink(api, routineId, { reusable, expiresInDays: days })
      if (link.url == null || link.url === '') throw new Error('The server did not return the share link.')
      setUrl(absoluteShareUrl(link.url))
    })}>Create link</Button>

  return <BottomSheet key={sharedSoFar ? 'outgoing' : 'create'} initialFocus={mode === 'link' && url != null ? '[data-share-copy]' : undefined} title={title} stacked returnFocus={returnFocus} onClose={onClose}
    action={<Button variant="ghost" onClick={onClose}>Close</Button>} footer={footer}>
    {!online && <p className="text-sm text-warn">{SHARE_NEEDS_CONNECTION}</p>}
    {error && <p role="alert" className="text-sm text-warn">{error}</p>}
    {sharedSoFar ? <>
      {outgoing.error && <p role="alert" className="text-sm text-warn">{errorMessage(outgoing.error)}</p>}
      <section aria-label="Links">
        <h3 className="font-condensed text-xs uppercase tracking-widest text-ink-dim">Links</h3>
        <ul>{links.map(row => <LinkRow key={row.id} row={row} disabled={busy || !online}
          onRevoke={() => void write(() => revokeShare(api, row.id!))} />)}</ul>
      </section>
      <section aria-label="Answered sends">
        <h3 className="font-condensed text-xs uppercase tracking-widest text-ink-dim">Answered sends</h3>
        <ul>{emails.map(row => <li key={row.id} className="border-b border-line py-3">
          <b className="text-sm">{row.recipient?.displayName}</b>
          <p className={caption}>{row.status && STATUS[row.status]}</p>
          <p className={caption}>Created {date(row.createdAt)}</p>
        </li>)}</ul>
      </section>
      <p className={caption}>Revoking a link stops new copies. Copies already added stay.</p>
    </> : <>
      <Segments disabled={busy} label="Delivery mode" value={mode} onChange={value => { setMode(value); setError(null) }}
        options={[{ value: 'email', label: 'Send to a person' }, { value: 'link', label: 'Create a link' }]} />
      <p className={caption}>They get exercises, order, sets, reps, times, rest and notes. Never weights or history.</p>
      {mode === 'email' ? <>
        <form id={formId} onSubmit={event => {
          event.preventDefault()
          void write(async () => { await sendByEmail(api, routineId, email.trim()); setEmail(''); setSent(true) })
        }}>
          <Field label="Email address" hint="They’ll find it on Train. They have 30 days to add it.">{({ id, describedBy }) => (
            <input id={id} aria-describedby={describedBy} type="email" autoComplete="email" required disabled={busy} value={email}
              onChange={event => { setEmail(event.target.value); setSent(false) }}
              className={`${TOUCH_MIN_CLASS} w-full border border-line-strong bg-surface px-3 py-2`} />
          )}</Field>
        </form>
        {pending !== undefined && <p className={notice}>The last synced version is shared</p>}
        {sent && <p className={notice} role="status">Sent, if that address has a Reprise account</p>}
        <p className={caption}>Pending sends are not shown in Shared so far.</p>
      </> : <>
        {pending !== undefined && <p className={notice}>The last synced version is shared</p>}
        <p className={caption}>Only people with a Reprise account can add it.</p>
        {url == null ? <>
          <div><p className="mb-2 font-condensed text-xs uppercase tracking-widest text-ink-dim">Who can add it</p>
            <Segments disabled={busy} label="Who can add it" value={reusable} onChange={setReusable}
              options={[{ value: false, label: 'One person' }, { value: true, label: 'Anyone with the link' }]} /></div>
          <div><p className="mb-2 font-condensed text-xs uppercase tracking-widest text-ink-dim">Expires in</p>
            <Segments disabled={busy} label="Link expiry" value={days} onChange={setDays}
              options={[{ value: 1, label: '1 day' }, { value: 7, label: '7 days' }, { value: 30, label: '30 days' }]} /></div>
        </> : <div className="space-y-3 border border-line-strong bg-surface p-4">
          <b>Link created</b>
          <p className={caption}>{reusable ? 'Anyone with the link' : 'One person'} · expires in {days} {days === 1 ? 'day' : 'days'}</p>
          <p className="select-all break-all text-sm">{url}</p>
          <p className={caption}>Shown only now. Copy or share it before closing.</p>
          <div className="flex gap-2"><Button variant="secondary" data-share-copy onClick={() => void copy()}>Copy</Button>
            {'share' in navigator && <Button variant="secondary" onClick={() => void share()}>Share</Button>}</div>
          {feedback && <p role="status" className={caption}>{feedback}</p>}
        </div>}
      </>}
      <Button variant="secondary" disabled={busy} onClick={() => { setSharedSoFar(true); setUrl(null); setError(null) }}>Shared so far</Button>
    </>}
  </BottomSheet>
}
