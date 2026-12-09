import { useEffect, useRef, useState, type FormEvent } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { Navigate } from 'react-router'
import { api } from '../api/instance'
import { useOnline } from '../api/online'
import Button from '../components/ui/Button'
import Field from '../components/ui/Field'
import SettingsInnerPage from '../components/settings/SettingsInnerPage'
import { TOUCH_MIN_CLASS } from '../components/ui/touch'
import { useSession } from '../features/auth/hooks/useSession'
import { createInvite, INVITE_NEEDS_CONNECTION, revokeInvite, type CreatedInvite, type InviteSummary } from '../features/invite/api'
import { INVITES_KEY, useInvites } from '../features/invite/queries'
import { inviteLink, inviteStatus, type InviteStatus } from '../features/invite/status'
import { useCopy } from '../lib/useCopy'

const DAYS = [1, 7, 30] as const
const caption = 'text-[13px] leading-[18px] text-ink-dim'
const eyebrow = 'font-condensed text-[13px] font-semibold uppercase tracking-widest text-ink-dim'
const CHIP = { PENDING: 'Pending', ACCEPTED: 'Accepted', EXPIRED: 'Expired' } as const satisfies Record<InviteStatus, string>

function day(iso: string | undefined): string {
  return iso == null ? '' : new Date(iso).toLocaleDateString('en-GB', { day: 'numeric', month: 'short' })
}

function created(iso: string | undefined, now: Date): string {
  if (iso == null) return ''
  return new Date(iso).toDateString() === now.toDateString() ? 'today' : day(iso)
}

function detail(invite: InviteSummary, status: InviteStatus, now: Date): string {
  if (status === 'ACCEPTED') return day(invite.acceptedAt)
  if (status === 'EXPIRED') return day(invite.expiresAt)
  return `Expires ${day(invite.expiresAt)} · created ${created(invite.createdAt, now)}`
}

function InviteRow({ invite, now, busy, online, onRevoke }: {
  invite: InviteSummary
  now: Date
  busy: boolean
  online: boolean
  onRevoke: (id: string) => Promise<void>
}) {
  const [confirming, setConfirming] = useState(false)
  const [rowError, setRowError] = useState<string | null>(null)
  const status = inviteStatus(invite, now)
  const name = invite.email ?? 'Anyone with the code'
  // Open invites share a name, so the buttons carry the expiry to stay distinguishable.
  const label = invite.email ?? `${name}, expires ${day(invite.expiresAt)}`

  async function revoke() {
    setRowError(null)
    try {
      await onRevoke(invite.id!)
    } catch (cause) {
      setRowError(cause instanceof Error ? cause.message : 'Could not revoke this invite.')
    }
  }

  return (
    <li className="grid grid-cols-[minmax(0,1fr)_auto] items-center gap-x-3 gap-y-1 border-b border-line bg-surface py-3 pr-3 pl-5">
      <span className="font-semibold [overflow-wrap:anywhere]">{name}</span>
      <span className="col-start-1 flex flex-wrap items-center gap-x-2 gap-y-1 text-[13px] leading-[18px] text-ink-dim">
        <span className={`border px-1 text-xs uppercase tracking-wide ${status === 'EXPIRED' ? 'border-line text-ink-mute' : 'border-line-strong'}`}>{CHIP[status]}</span>
        {detail(invite, status, now)}
      </span>
      {status === 'PENDING' && invite.id != null && !confirming && (
        <Button variant="secondary" className="col-start-2 row-span-2 row-start-1 text-sm" aria-label={`Revoke ${label}`} disabled={!online || busy}
          onClick={() => { setConfirming(true); setRowError(null) }}>Revoke</Button>
      )}
      {confirming && (
        <div className="col-span-2 mt-1 grid gap-2 border border-warn px-3 py-2 text-[13px] leading-[18px]">
          <span>Revoke this invite? The code stops working at once.</span>
          <div className="flex gap-2">
            <Button variant="secondary" className="flex-1 text-sm" aria-label={`Confirm revoke ${label}`} disabled={!online || busy} onClick={() => void revoke()}>Revoke</Button>
            <Button variant="ghost" className="flex-1 text-sm" aria-label={`Keep ${label}`} onClick={() => { setConfirming(false); setRowError(null) }}>Keep</Button>
          </div>
          {rowError !== null && <p role="alert" className="text-warn">{rowError}</p>}
        </div>
      )}
    </li>
  )
}

/** The raw code exists only in this component's state: the server keeps a digest and never shows it again. */
function CodeBox({ invite, onDone }: { invite: CreatedInvite; onDone: () => void }) {
  const { copied, copyError, copy } = useCopy()
  const box = useRef<HTMLDivElement>(null)
  const code = invite.code ?? ''
  const [shareError, setShareError] = useState<string | null>(null)

  // The form that held focus is gone, so land on the first action rather than on the page top.
  useEffect(() => { box.current?.querySelector('button')?.focus() }, [])

  async function share() {
    setShareError(null)
    try {
      await navigator.share({ url: inviteLink(window.location.origin, code) })
    } catch (failure) {
      if (!(failure instanceof DOMException && failure.name === 'AbortError')) setShareError('Sharing failed. Copy the code instead.')
    }
  }

  return (
    <>
      <div ref={box} role="status" className="mx-5 grid gap-2.5 border border-accent bg-surface p-3.5">
        <span className={eyebrow}>Invite code</span>
        <span className="select-all border border-line-strong bg-ground p-2.5 font-condensed text-xl leading-6 font-semibold tracking-wider [overflow-wrap:anywhere]">{code}</span>
        <p className={caption}>{invite.email == null ? 'For anyone with the code' : `For ${invite.email}`} · expires {day(invite.expiresAt)}</p>
        <p className={caption}><b className="text-ink">Shown only now.</b> Copy or share it before you leave this page.</p>
        <div className="flex gap-2">
          <Button variant="secondary" className="flex-1" onClick={() => void copy(code)}>Copy code</Button>
          {'share' in navigator && <Button variant="secondary" className="flex-1" onClick={() => void share()}>Share link</Button>}
        </div>
        {copied && <p role="status" className={caption}>Copied.</p>}
        {copyError && <p role="status" className={caption}>Select and copy it manually.</p>}
        {shareError !== null && <p role="alert" className="text-[13px] leading-[18px] text-warn">{shareError}</p>}
      </div>
      <div className="px-5 pt-3"><Button variant="secondary" className="w-full" onClick={onDone}>Invite someone else</Button></div>
    </>
  )
}

/** Administrators only: anyone else is sent back before the invite list is requested. */
export default function SettingsInvitesPage() {
  const { user, loading } = useSession()
  if (loading) return null
  if (user?.role !== 'ADMIN') return <Navigate to="/settings" replace />
  return <InvitesContent />
}

function InvitesContent() {
  const queryClient = useQueryClient()
  const online = useOnline()
  const { data: invites, error: listError, isPending } = useInvites(api, online)
  const [email, setEmail] = useState('')
  const [days, setDays] = useState<(typeof DAYS)[number]>(7)
  const [issued, setIssued] = useState<CreatedInvite | null>(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const now = new Date()

  async function create(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!online || busy) return
    setBusy(true)
    setError(null)
    try {
      const trimmed = email.trim()
      const result = await createInvite(api, { ...(trimmed === '' ? {} : { email: trimmed }), expiresInDays: days })
      if (result.code == null || result.code === '') throw new Error('The server did not return the invite code.')
      setIssued(result)
      setEmail('')
      await queryClient.invalidateQueries({ queryKey: INVITES_KEY })
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : 'The invite could not be created.')
    } finally {
      setBusy(false)
    }
  }

  async function revoke(id: string) {
    setBusy(true)
    try {
      await revokeInvite(api, id)
      await queryClient.invalidateQueries({ queryKey: INVITES_KEY })
    } finally {
      setBusy(false)
    }
  }

  const sorted = [...(invites ?? [])].sort((a, b) => (b.createdAt ?? '').localeCompare(a.createdAt ?? ''))

  return (
    <SettingsInnerPage title="Invites">
      <p className={`${caption} -mt-3 mb-5`}>Reprise is invite-only. One code lets one person create an account.</p>
      <div className="-mx-5">
        {issued === null ? (
          <>
            <h2 className={`${eyebrow} px-5 pb-2`}>Invite someone</h2>
            <form onSubmit={(event) => void create(event)} className="mb-6 grid gap-4 px-5">
              <Field label="Email (optional)" hint="Only this address can use the code. Leave it empty for whoever you give it to.">{({ id, describedBy }) => (
                <input id={id} aria-describedby={describedBy} type="email" autoComplete="off" inputMode="email" autoCapitalize="off" maxLength={255} placeholder="friend@example.com"
                  value={email} onChange={(event) => setEmail(event.target.value)}
                  className={`${TOUCH_MIN_CLASS} min-w-0 border border-line-strong bg-surface px-3 py-2 text-ink`} />
              )}</Field>
              <div role="group" aria-label="Expires in" className="grid gap-1">
                <span className={eyebrow}>Expires in</span>
                <div className="grid auto-cols-fr grid-flow-col border border-line-strong">
                  {DAYS.map((option) => (
                    <button key={option} type="button" aria-pressed={days === option} onClick={() => setDays(option)}
                      className={`${TOUCH_MIN_CLASS} text-sm font-semibold ${days === option ? 'bg-surface text-ink shadow-[inset_0_-2px_currentColor]' : 'text-ink-dim'}`}>
                      {option} {option === 1 ? 'day' : 'days'}
                    </button>
                  ))}
                </div>
              </div>
              <Button type="submit" size="lg" disabled={busy || !online}>Create invite</Button>
              {!online && <p className="text-[13px] leading-[18px] text-warn">{INVITE_NEEDS_CONNECTION}</p>}
              {error !== null && <p role="alert" className="text-[13px] leading-[18px] text-warn">{error}</p>}
            </form>
          </>
        ) : <CodeBox invite={issued} onDone={() => setIssued(null)} />}

        <div className="flex items-baseline justify-between px-5 pt-6 pb-2">
          <h2 className={eyebrow}>Your invites</h2>
          {sorted.length > 0 && <span className="font-condensed text-[13px] text-ink-dim">{sorted.length}</span>}
        </div>
        {listError != null && <p role="alert" className="px-5 text-[13px] leading-[18px] text-warn">{listError.message}</p>}
        {invites === undefined && listError == null && (
          <p className={`${caption} px-5 pb-6`}>{online && isPending ? 'Loading invites…' : 'The invite list needs a connection.'}</p>
        )}
        {invites !== undefined && sorted.length === 0 && <p className={`${caption} px-5 pb-6`}>No invites yet. Create one above to let someone in.</p>}
        {sorted.length > 0 && (
          <>
            <ul className="border-t border-line">
              {sorted.map((invite) => <InviteRow key={invite.id} invite={invite} now={now} busy={busy} online={online} onRevoke={revoke} />)}
            </ul>
            <p className={`${caption} px-5 pt-3 pb-6`}>Codes are never shown again. Lost one? Revoke it and create another.</p>
          </>
        )}
      </div>
    </SettingsInnerPage>
  )
}
