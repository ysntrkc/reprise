import { useRef, useState } from 'react'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { useNavigate } from 'react-router'
import { api } from '../../api/instance'
import { ProblemError } from '../../api/problem'
import { useOnline } from '../../api/online'
import { db } from '../../db/schema'
import { pullAfterWrite } from '../../db/sync'
import BottomSheet from '../../components/ui/BottomSheet'
import Button from '../../components/ui/Button'
import { acceptIncoming, declineIncoming, previewIncoming, SHARE_NEEDS_CONNECTION, type IncomingShare } from './api'
import { INCOMING_SHARES_KEY, useIncomingShares } from './queries'
import SharedRoutinePreview from './SharedRoutinePreview'

export default function SharedWithYou() {
  const online = useOnline()
  const incoming = useIncomingShares(api, online)
  const queryClient = useQueryClient()
  const navigate = useNavigate()
  const returnFocus = useRef<HTMLButtonElement>(null)
  const [selected, setSelected] = useState<IncomingShare | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const preview = useQuery({
    queryKey: ['routine-shares', 'preview', selected?.id],
    queryFn: () => previewIncoming(api, selected!.id!),
    enabled: online && selected?.id != null,
    retry: false,
  })
  const shares = incoming.data ?? []

  async function respond(accept: boolean) {
    if (busy || !online || selected?.id == null) return
    setBusy(true)
    setError(null)
    try {
      if (accept) {
        const routineId = await acceptIncoming(api, selected.id)
        // The write succeeded; a failed mirror pull must not prevent opening the new routine.
        await pullAfterWrite(db, api).catch(() => {})
        await queryClient.invalidateQueries({ queryKey: INCOMING_SHARES_KEY })
        await navigate(`/routines/${routineId}`)
      } else {
        await declineIncoming(api, selected.id)
        await queryClient.invalidateQueries({ queryKey: INCOMING_SHARES_KEY })
        setSelected(null)
      }
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : 'Sharing failed. Try again.')
      if (failure instanceof ProblemError && failure.problem.status === 404) {
        await queryClient.invalidateQueries({ queryKey: INCOMING_SHARES_KEY })
      }
    } finally {
      setBusy(false)
    }
  }

  const close = () => { if (!busy) setSelected(null) }

  return <>
    {online && shares.length > 0 && <section aria-label="Shared with you">
      <div className="flex justify-between px-5 pt-6 pb-2 text-xs text-ink-dim">
        <h2 className="uppercase tracking-widest">Shared with you</h2><span>{shares.length} {shares.length === 1 ? 'routine' : 'routines'}</span>
      </div>
      <ul>{shares.map(share => <li key={share.id}><button type="button" disabled={busy || share.id == null}
        className="flex min-h-touch w-full items-center justify-between border-b border-line px-5 py-4 text-left"
        onClick={event => { if (busy) return; returnFocus.current = event.currentTarget; setError(null); setSelected(share) }}>
        <span><b className="block">{share.routineName}</b><span className="block text-sm text-ink-dim">From {share.sharedBy?.displayName} · {share.exerciseCount ?? 0} {share.exerciseCount === 1 ? 'exercise' : 'exercises'}</span></span>
        <span aria-hidden="true">›</span>
      </button></li>)}</ul>
    </section>}
    {selected && <BottomSheet title="Shared with you" initialFocus={busy ? '[data-share-close]' : undefined} returnFocus={returnFocus} onClose={close}
      action={<Button variant="ghost" data-share-close aria-disabled={busy} className="aria-disabled:border-transparent aria-disabled:bg-raise aria-disabled:text-ink-mute" onClick={close}>Close</Button>}
      footer={<div className="flex gap-3">
        <Button variant="secondary" disabled={busy || !online} onClick={() => void respond(false)}>Decline</Button>
        <Button size="lg" className="flex-1" disabled={busy || !online || !preview.data} onClick={() => void respond(true)}>Add to my routines</Button>
      </div>}>
      {preview.data ? <SharedRoutinePreview routine={preview.data} /> : online && !preview.error && <p role="status">Loading…</p>}
      {!online && <p className="mt-4 text-sm text-warn">{SHARE_NEEDS_CONNECTION}</p>}
      {(error || preview.error) && <p role="alert" className="mt-4 text-sm text-warn">{error ?? preview.error?.message}</p>}
    </BottomSheet>}
  </>
}
