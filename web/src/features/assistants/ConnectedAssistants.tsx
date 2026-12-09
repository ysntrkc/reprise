import { useState } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import type { ApiClient } from '../../api/client'
import { api } from '../../api/instance'
import { useOnline } from '../../api/online'
import { ProblemError } from '../../api/problem'
import { TOUCH_MIN_CLASS } from '../../components/ui/touch'
import { scopeLabel } from '../apitoken/scopes'
import { ASSISTANT_NEEDS_CONNECTION, revokeGrant, type Grant } from './api'
import { GRANTS_KEY, useGrants } from './queries'

const BUTTON_CLASS = `${TOUCH_MIN_CLASS} inline-flex items-center justify-center rounded-control border border-line px-3 text-sm text-ink disabled:opacity-60`

function errorText(cause: unknown): string {
  if (cause instanceof ProblemError && cause.problem.detail != null && cause.problem.detail !== '') return cause.problem.detail
  if (cause instanceof Error && cause.message !== '') return cause.message
  return 'Could not revoke this assistant.'
}

function GrantRow({ grant, online, busy, onRevoke }: {
  grant: Grant
  online: boolean
  busy: boolean
  onRevoke: (id: string) => Promise<void>
}) {
  const [confirming, setConfirming] = useState(false)
  const [rowError, setRowError] = useState<string | null>(null)
  const name = grant.clientName ?? ''

  async function handleRevoke() {
    if (grant.id == null) return
    setRowError(null)
    try {
      await onRevoke(grant.id)
      setConfirming(false)
    } catch (cause) {
      setRowError(errorText(cause))
    }
  }

  return (
    <li className="border border-line bg-surface p-4 text-sm text-ink">
      <p className="text-base font-semibold">{grant.clientName}</p>
      <p className="text-xs text-ink-dim">{grant.clientHost}</p>
      <div className="my-2 flex flex-wrap gap-1">
        {(grant.scopes ?? []).map((scope) => (
          <span key={scope} className="rounded-control border border-line px-2 py-1 text-xs text-ink-dim">{scopeLabel(scope)}</span>
        ))}
      </div>
      <p className="text-xs text-ink-dim">Connected {grant.createdAt == null ? '—' : new Date(grant.createdAt).toLocaleDateString()}</p>
      <p className="text-xs text-ink-dim">{grant.lastUsedAt == null ? 'Never used' : `Last used ${new Date(grant.lastUsedAt).toLocaleDateString()}`}</p>
      {confirming ? (
        <div className="mt-3 flex flex-wrap items-center gap-2 border-t border-warn pt-3">
          <span>Revoke this assistant?</span>
          <button type="button" aria-label={`Confirm revoke ${name}`} className={BUTTON_CLASS} disabled={!online || busy} onClick={() => void handleRevoke()}>Revoke</button>
          <button type="button" aria-label={`Keep ${name}`} className={BUTTON_CLASS} onClick={() => { setConfirming(false); setRowError(null) }}>Keep</button>
          {rowError !== null && <p role="alert" className="text-xs text-warn">{rowError}</p>}
        </div>
      ) : (
        <button type="button" aria-label={`Revoke ${name}`} className={`${BUTTON_CLASS} mt-2`} disabled={!online || busy || grant.id == null} onClick={() => { setConfirming(true); setRowError(null) }}>Revoke</button>
      )}
    </li>
  )
}

export default function ConnectedAssistants({ apiClient = api }: { apiClient?: ApiClient }) {
  const queryClient = useQueryClient()
  const online = useOnline()
  const { data: grants, error: listError, isPending } = useGrants(apiClient, online)
  const [busy, setBusy] = useState(false)

  async function revoke(id: string) {
    setBusy(true)
    try {
      try {
        await revokeGrant(apiClient, id)
      } catch (cause) {
        // Already revoked elsewhere (another device, a password reset): the list is simply stale.
        if (!(cause instanceof ProblemError && cause.problem.status === 404)) throw cause
      }
      await queryClient.invalidateQueries({ queryKey: GRANTS_KEY })
    } finally {
      setBusy(false)
    }
  }

  return (
    <section className="mb-6">
      <h2 className="mb-3 font-condensed text-[13px] font-semibold uppercase tracking-widest text-ink-dim">Connected assistants</h2>
      {!online && <p className="mb-2 text-xs text-ink-dim">{ASSISTANT_NEEDS_CONNECTION}.</p>}
      {grants !== undefined ? grants.length === 0 ? <p className="text-xs text-ink-dim">No assistants connected yet.</p> : (
        <ul className="flex flex-col gap-2">{grants.map((grant) => <GrantRow key={grant.id} grant={grant} online={online} busy={busy} onRevoke={revoke} />)}</ul>
      ) : !online ? <p className="text-xs text-ink-dim">The list of assistants needs a connection.</p> : listError !== null ? <p role="alert" className="text-xs text-warn">{listError.message}</p> : isPending ? <p className="text-xs text-ink-dim">Loading assistants…</p> : null}
    </section>
  )
}
