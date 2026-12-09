import { useEffect, useRef, useState, type FormEvent } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { Link } from 'react-router'
import type { ApiClient } from '../../api/client'
import { api } from '../../api/instance'
import { useOnline } from '../../api/online'
import { ProblemError } from '../../api/problem'
import Button from '../../components/ui/Button'
import Field from '../../components/ui/Field'
import { TOUCH_MIN_CLASS } from '../../components/ui/touch'
import { useCopy } from '../../lib/useCopy'
import {
  API_TOKEN_NEEDS_CONNECTION,
  createApiToken,
  revokeApiToken,
  type ApiToken,
  type CreateApiTokenDraft,
} from './api'
import { API_TOKENS_KEY, useApiTokens } from './queries'
import { symptomScopeWarning, TOKEN_SCOPE_ROWS } from './scopes'

type Scope = CreateApiTokenDraft['scopes'][number]
const BUTTON_CLASS = `${TOUCH_MIN_CLASS} inline-flex items-center justify-center rounded-control border border-line px-3 text-sm text-ink disabled:opacity-60`

function relativeTime(iso: string): string {
  const minutes = Math.max(0, Math.round((Date.now() - new Date(iso).getTime()) / 60_000))
  if (!Number.isFinite(minutes) || minutes > 30 * 24 * 60) return new Date(iso).toLocaleDateString()
  const formatter = new Intl.RelativeTimeFormat('en', { numeric: 'auto' })
  if (minutes < 60) return formatter.format(-minutes, 'minute')
  const hours = Math.round(minutes / 60)
  if (hours < 24) return formatter.format(-hours, 'hour')
  return formatter.format(-Math.round(hours / 24), 'day')
}

function TokenRow({ token, online, busy, onRevoke }: {
  token: ApiToken
  online: boolean
  busy: boolean
  onRevoke: (id: string) => Promise<void>
}) {
  const [confirming, setConfirming] = useState(false)
  const [rowError, setRowError] = useState<string | null>(null)
  const name = token.name == null ? '' : token.name

  async function handleRevoke() {
    if (token.id == null) return
    setRowError(null)
    try {
      await onRevoke(token.id)
      setConfirming(false)
    } catch (cause) {
      if (cause instanceof ProblemError && cause.problem.detail != null && cause.problem.detail !== '') {
        setRowError(cause.problem.detail)
      } else if (cause instanceof Error && cause.message != null && cause.message !== '') {
        setRowError(cause.message)
      } else {
        setRowError('Could not revoke this token.')
      }
    }
  }

  return (
    <li className="border border-line bg-surface p-4 text-sm text-ink">
      <p className="text-base font-semibold">{token.name}</p>
      <p className="font-mono text-xs text-ink-dim">{token.tokenPrefix}</p>
      <div className="my-2 flex flex-wrap gap-1">
        {(token.scopes ?? []).map((scope) => (
          <span key={scope} className={`rounded-control border px-2 py-1 text-xs font-semibold ${scope.startsWith('symptoms:') ? 'border-warn text-warn' : 'border-line-strong text-ink-dim'}`}>{scope}</span>
        ))}
      </div>
      <p className="text-xs text-ink-dim">Last used: {token.lastUsedAt == null ? 'Never' : relativeTime(token.lastUsedAt)}</p>
      <p className="text-xs text-ink-dim">Expires {token.expiresAt == null ? '—' : new Date(token.expiresAt).toLocaleDateString()}</p>
      {confirming ? (
        <div className="mt-3 flex flex-wrap items-center gap-2 border-t border-warn pt-3">
          <span>Revoke this token?</span>
          <button
            type="button"
            aria-label={`Confirm revoke ${name}`}
            className={BUTTON_CLASS}
            disabled={!online || busy}
            onClick={() => void handleRevoke()}
          >
            Revoke
          </button>
          <button
            type="button"
            aria-label={`Keep ${name}`}
            className={BUTTON_CLASS}
            onClick={() => { setConfirming(false); setRowError(null) }}
          >
            Keep
          </button>
          {rowError !== null && <p role="alert" className="text-xs text-warn">{rowError}</p>}
        </div>
      ) : (
        <button
          type="button"
          aria-label={`Revoke ${name}`}
          className={`${BUTTON_CLASS} mt-2`}
          disabled={!online || busy || token.id == null}
          onClick={() => { setConfirming(true); setRowError(null) }}
        >
          Revoke
        </button>
      )}
    </li>
  )
}

export default function ApiTokensSection({ apiClient = api }: { apiClient?: ApiClient }) {
  const queryClient = useQueryClient()
  const online = useOnline()
  const { data: tokens, error: listError, isPending } = useApiTokens(apiClient, online)
  const [name, setName] = useState('')
  const [scopes, setScopes] = useState<Scope[]>([])
  const [expiresInDays, setExpiresInDays] = useState(90)
  const [rawToken, setRawToken] = useState<string | null>(null)
  const rawTokenInputRef = useRef<HTMLInputElement | null>(null)
  const { copied, copyError, copy, reset: resetCopy } = useCopy()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    if (rawToken !== null) {
      rawTokenInputRef.current?.focus()
    }
  }, [rawToken])

  useEffect(() => {
    return () => {
      setRawToken(null)
    }
  }, [])

  function toggleScope(scope: Scope) {
    setScopes((current) => current.includes(scope) ? current.filter((item) => item !== scope) : [...current, scope])
  }

  async function create(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!online || busy || name.trim() === '' || scopes.length === 0) return
    setBusy(true)
    setError(null)
    try {
      const created = await createApiToken(apiClient, { name: name.trim(), scopes, expiresInDays })
      if (created.token == null) throw new Error('The server did not return a token.')
      setRawToken(created.token)
      await queryClient.invalidateQueries({ queryKey: API_TOKENS_KEY })
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : 'The token could not be created.')
    } finally {
      setBusy(false)
    }
  }

  async function revoke(id: string) {
    setBusy(true)
    setError(null)
    try {
      await revokeApiToken(apiClient, id)
      await queryClient.invalidateQueries({ queryKey: API_TOKENS_KEY })
    } finally {
      setBusy(false)
    }
  }

  const symptomWarning = symptomScopeWarning(scopes)

  return (
    <section className="mb-6">
      <p className="mb-3 text-xs text-ink-dim">Personal tokens let an assistant or script use your Reprise data. Each token only reaches what you tick.</p>
      {rawToken === null ? (
        <form onSubmit={(event) => void create(event)} className="mb-4 flex flex-col gap-3">
          <Field label="Token name">{({ id }) => (
            <input id={id} type="text" maxLength={80} value={name} onChange={(event) => setName(event.target.value)} className={`${TOUCH_MIN_CLASS} rounded-control border border-line bg-surface px-3 text-ink`} />
          )}</Field>
          <fieldset className="flex flex-col border-t border-line">
            <legend className="mb-1 text-sm text-ink">Access</legend>
            <div aria-hidden="true" className="grid grid-cols-[minmax(0,1fr)_76px_76px] border-b border-line text-center font-condensed font-condensed text-[13px] font-semibold uppercase tracking-widest text-ink-dim">
              <span className="text-left">Resource</span><span>Read</span><span>Write</span>
            </div>
            {TOKEN_SCOPE_ROWS.map((row) => (
              <div key={row.label} className="grid grid-cols-[minmax(0,1fr)_76px_76px] items-center border-b border-line text-sm text-ink">
                <span className="text-[15px]">{row.label}</span>
                {([['Read', row.read], [row.writeName, row.write]] as const).map(([name, scope]) => scope === null
                  ? <span key={name} aria-hidden="true" className="text-center text-ink-mute">—</span>
                  : <label key={scope} className={`${TOUCH_MIN_CLASS} flex items-center justify-center gap-1`}>
                    <input className="size-[22px] accent-accent" type="checkbox" aria-label={`${row.label} ${name}`} aria-describedby={scope.startsWith('symptoms:') ? 'symptom-scope-warning' : undefined} checked={scopes.includes(scope as Scope)} onChange={() => toggleScope(scope as Scope)} /><span className="sr-only">{name}</span>
                  </label>)}
              </div>
            ))}
            <p id="symptom-scope-warning" role="status" aria-live="polite" className={`text-xs text-warn ${symptomWarning !== null ? 'mt-2 border border-warn bg-surface p-3' : ''}`}>{symptomWarning ?? ''}</p>
          </fieldset>
          <p className="text-xs text-ink-dim">Write access also needs the server's assistant-write switch, which is off by default.</p>
          <Field label="Expires after">{({ id }) => (
            <select id={id} value={expiresInDays} onChange={(event) => setExpiresInDays(Number(event.target.value))} className={`${TOUCH_MIN_CLASS} rounded-control border border-line bg-surface px-3 text-ink`}>
              <option value={30}>30 days</option><option value={90}>90 days</option><option value={365}>365 days</option>
            </select>
          )}</Field>
          <Button type="submit" size="lg" className="w-full" disabled={!online || busy || name.trim() === '' || scopes.length === 0}>Create token</Button>
        </form>
      ) : (
        <div className="mb-4 border border-accent bg-accent-tint p-4">
          <label className="flex flex-col gap-1 text-sm text-ink">New API token
            <input ref={rawTokenInputRef} readOnly value={rawToken} onFocus={(event) => event.target.select()} className={`${TOUCH_MIN_CLASS} w-full rounded-control border border-line bg-surface px-3 font-mono text-sm text-ink`} />
          </label>
          <p className="mt-2 text-xs text-ink-dim">You will not see this token again.</p>
          <div className="mt-2 flex gap-2">
            <Button variant="secondary" onClick={() => void copy(rawToken)}>{copied ? 'Copied' : 'Copy'}</Button>
            <Button onClick={() => { setRawToken(null); resetCopy(); setName(''); setScopes([]) }}>Done</Button>
          </div>
          {copyError && <p role="status" className="mt-2 text-xs text-ink-dim">Select and copy it manually</p>}
          <Link to="/settings/assistants?tab=claude-code" className={`${TOUCH_MIN_CLASS} mt-2 inline-flex items-center text-xs text-ink-dim underline`}>How to connect an assistant</Link>
        </div>
      )}
      {!online && <p className="mb-2 text-xs text-ink-dim">{API_TOKEN_NEEDS_CONNECTION}.</p>}
      {error !== null && <p role="alert" className="mb-2 text-xs text-warn">{error}</p>}
      <h2 className="mb-3 font-condensed text-[13px] font-semibold uppercase tracking-widest text-ink-dim">Your tokens{tokens !== undefined && <span aria-hidden="true" className="ml-2 font-mono">{tokens.length}</span>}</h2>
      {tokens !== undefined ? tokens.length === 0 ? <p className="text-xs text-ink-dim">No tokens yet.</p> : (
        <ul className="flex flex-col gap-2">{tokens.map((token) => <TokenRow key={token.id} token={token} online={online} busy={busy} onRevoke={revoke} />)}</ul>
      ) : !online ? <p className="text-xs text-ink-dim">The token list needs a connection.</p> : listError !== null ? <p role="alert" className="text-xs text-warn">{listError.message}</p> : isPending ? <p className="text-xs text-ink-dim">Loading tokens…</p> : null}
    </section>
  )
}
