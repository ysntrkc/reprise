import { useEffect, useState } from 'react'
import { useNavigate, useSearchParams } from 'react-router'
import { api } from '../../api/instance'
import { useOnline } from '../../api/online'
import { ProblemError } from '../../api/problem'
import Button from '../../components/ui/Button'
import { TOUCH_MIN_CLASS } from '../../components/ui/touch'
import { db } from '../../db/schema'
import { signOut } from '../../db/tokens'
import { unsubscribeThisDevice } from '../reminder/subscribe'
import { useSession } from '../auth/hooks/useSession'
import { isWriteScope, scopeLabel } from '../apitoken/scopes'
import {
  approveAuthorizationRequest,
  ASSISTANT_NEEDS_CONNECTION,
  denyAuthorizationRequest,
  getAuthorizationRequest,
  type AuthorizationRequest,
} from './api'
import { leaveTo, loginPathFor } from './consentLink'

const EXPIRED = 'This sign-in request has expired. Start again from your assistant.'

type Load = { state: 'loading' } | { state: 'expired' } | { state: 'error'; message: string } | { state: 'ready'; request: AuthorizationRequest }

function messageOf(cause: unknown, fallback: string): string {
  return cause instanceof Error && cause.message !== '' ? cause.message : fallback
}

export default function ConsentPage() {
  const [params] = useSearchParams()
  const id = params.get('request')
  const navigate = useNavigate()
  const { user } = useSession()
  const online = useOnline()
  const [load, setLoad] = useState<Load>(id == null || id === '' ? { state: 'expired' } : { state: 'loading' })
  const [checked, setChecked] = useState<string[]>([])
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    if (id == null || id === '' || !online) return
    let cancelled = false
    getAuthorizationRequest(api, id).then(
      (request) => {
        if (cancelled) return
        setChecked((request.requestedScopes ?? []).filter((scope) => !isWriteScope(scope)))
        setLoad({ state: 'ready', request })
      },
      (cause: unknown) => {
        if (cancelled) return
        if (cause instanceof ProblemError && cause.problem.status === 404) setLoad({ state: 'expired' })
        else setLoad({ state: 'error', message: messageOf(cause, 'The request could not be loaded.') })
      },
    )
    return () => { cancelled = true }
  }, [id, online])

  const email = user !== null && typeof user.email === 'string' ? user.email : null

  async function decide(approve: boolean) {
    if (id == null || load.state !== 'ready') return
    setBusy(true)
    setError(null)
    try {
      const requested = load.request.requestedScopes ?? []
      const to = approve
        ? await approveAuthorizationRequest(api, id, requested.filter((scope) => checked.includes(scope)))
        : await denyAuthorizationRequest(api, id)
      leaveTo(to)
    } catch (cause) {
      if (cause instanceof ProblemError && cause.problem.status === 404) {
        setLoad({ state: 'expired' })
        return
      }
      setError(messageOf(cause, 'Something went wrong. Try again.'))
      setBusy(false)
    }
  }

  async function switchAccount() {
    setBusy(true)
    setError(null)
    try {
      // signOut wipes the device, outbox included, so unsent work blocks the switch.
      if ((await db.outbox.count()) + (await db.deadLetters.count()) > 0) {
        setError('This device has unsent changes. Sync or sign out from Settings first, so nothing is lost.')
        setBusy(false)
        return
      }
      await unsubscribeThisDevice(api)
      await signOut(db)
      void navigate(loginPathFor(id), { replace: true })
    } catch (cause) {
      setError(messageOf(cause, 'Sign out could not complete. Nothing was deleted. Try again.'))
      setBusy(false)
    }
  }

  function toggle(scope: string) {
    setChecked((current) => (current.includes(scope) ? current.filter((s) => s !== scope) : [...current, scope]))
  }

  if (load.state === 'expired') return <Shell><p role="alert" className="text-sm text-ink">{EXPIRED}</p></Shell>
  if (!online && load.state !== 'ready') return <Shell><p className="text-sm text-ink">{ASSISTANT_NEEDS_CONNECTION}.</p></Shell>
  if (load.state === 'loading') return <Shell><p className="text-sm text-ink-dim">Loading…</p></Shell>
  if (load.state === 'error') return <Shell><p role="alert" className="text-sm text-warn">{load.message}</p></Shell>

  const { request } = load
  const unavailable = request.unavailableScopes ?? []
  return (
    <Shell>
      <h1 className="mt-6 mb-3 font-condensed text-[31px] leading-9 font-bold text-ink">{request.clientName} wants to use your Reprise account</h1>
      <p className="text-sm text-ink-dim">{request.clientHost}</p>
      {request.redirectHost != null && <p className="text-sm text-ink-dim">You'll return to {request.redirectHost}.</p>}
      {email !== null && (
        <p className="text-sm text-ink-dim">
          Signed in as {email}{' '}
          <button type="button" className={`${TOUCH_MIN_CLASS} inline-flex items-center underline disabled:opacity-50`} disabled={busy} onClick={() => void switchAccount()}>
            Not you? Sign out
          </button>
        </p>
      )}
      <p className="mb-4 text-xs text-ink-dim">After you switch account this request will show as expired. Start again from your assistant.</p>
      {request.loopback === true && (
        <p role="note" className="mb-4 border border-warn bg-surface p-3 text-sm text-warn">
          An app on this computer ({request.clientName}) will receive access
        </p>
      )}
      {!online && <p className="mb-3 text-sm text-ink">{ASSISTANT_NEEDS_CONNECTION}.</p>}
      <fieldset className="mb-2 flex flex-col">
        <legend className="mb-1 font-condensed text-[13px] font-semibold uppercase tracking-widest text-ink-dim">Allow access to</legend>
        {(request.requestedScopes ?? []).map((scope) => (
          <label key={scope} className={`${TOUCH_MIN_CLASS} flex min-h-[52px] items-center gap-3 border-b border-line text-sm text-ink`}>
            <input className="size-[22px] accent-accent" type="checkbox" checked={checked.includes(scope)} onChange={() => toggle(scope)} />
            {scopeLabel(scope)}
          </label>
        ))}
      </fieldset>
      <p className="mb-2 text-xs text-ink-dim">Write access also needs the server's assistant-write switch, which is off by default.</p>
      {unavailable.length > 0 && <p className="mb-4 text-xs text-ink-dim">Not offered: {unavailable.join(', ')}</p>}
      {error !== null && <p role="alert" className="mb-3 text-sm text-warn">{error}</p>}
      <footer className="mt-auto flex gap-3 border-t border-line pt-4 pb-[max(16px,env(safe-area-inset-bottom))]">
        <Button variant="secondary" disabled={!online || busy} onClick={() => void decide(false)}>Deny</Button>
        <Button size="lg" className="flex-1" disabled={!online || busy || checked.length === 0} onClick={() => void decide(true)}>Approve</Button>
      </footer>
    </Shell>
  )
}

function Shell({ children }: { children: React.ReactNode }) {
  return <main className="mx-auto flex min-h-dvh max-w-md flex-col px-5 pt-8 text-ink"><p className="flex items-center gap-2 text-xl font-semibold">
    <svg aria-hidden="true" viewBox="0 0 32 32" className="size-6 shrink-0"><rect width="32" height="32" className="fill-accent" /><path d="M4 16h24M8.5 9v14M23.5 9v14" className="stroke-accent-ink" strokeWidth="3" /></svg>
    Reprise
  </p>{children}</main>
}
