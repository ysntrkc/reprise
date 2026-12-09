import { useState } from 'react'
import { useNavigate, useParams } from 'react-router'
import { useQuery } from '@tanstack/react-query'
import { api } from '../../api/instance'
import { useOnline } from '../../api/online'
import { ProblemError } from '../../api/problem'
import Button from '../../components/ui/Button'
import { db } from '../../db/schema'
import { pullAfterWrite } from '../../db/sync'
import { acceptLink, previewLink } from './api'
import { isShareToken } from './shareLink'
import SharedRoutinePreview from './SharedRoutinePreview'

function is404(error: unknown): boolean {
  return error instanceof ProblemError && error.problem.status === 404
}

function getAcceptErrorMessage(failure: unknown): string {
  if (failure instanceof ProblemError && failure.problem.code === 'CANNOT_ACCEPT_OWN_SHARE') {
    return 'You can’t add your own shared routine.'
  }
  if (failure instanceof ProblemError) {
    return failure.problem.detail
  }
  if (failure instanceof Error) {
    return failure.message
  }
  return 'Sharing failed. Try again.'
}

export default function SharePage() {
  const { token } = useParams<{ token: string }>()
  const navigate = useNavigate()
  const online = useOnline()
  const validToken = isShareToken(token)

  const [unavailableToken, setUnavailableToken] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const [acceptError, setAcceptError] = useState<string | null>(null)

  const preview = useQuery({
    queryKey: ['routine-shares', 'preview-token', token],
    queryFn: () => previewLink(api, token!),
    enabled: validToken && online,
    retry: false,
  })

  async function handleAccept() {
    if (busy || !online || !token) return
    setBusy(true)
    setAcceptError(null)
    try {
      const routineId = await acceptLink(api, token)
      // The write succeeded; a failed mirror pull must not prevent opening the new routine.
      await pullAfterWrite(db, api).catch(() => {})
      await navigate(`/routines/${routineId}`)
    } catch (failure) {
      if (is404(failure)) setUnavailableToken(token)
      else setAcceptError(getAcceptErrorMessage(failure))
    } finally {
      setBusy(false)
    }
  }

  const dead = !validToken || unavailableToken === token || is404(preview.error)

  return (
    <div className="flex min-h-dvh flex-col bg-ground text-ink">
      <div className="flex-1 overflow-y-auto">
        <header className="flex min-h-[52px] items-center px-5 pt-4">
          <h2 className="font-condensed text-[13px] font-semibold uppercase tracking-widest text-ink-dim">
            Reprise · Shared routine
          </h2>
        </header>

        {dead ? (
          <div className="grid gap-5 px-5 py-12">
            <h3 className="font-condensed text-[36px] leading-[40px] font-bold">This link is no longer available</h3>
            <p className="text-sm text-ink-dim">Ask the person who shared it for a new link.</p>
            <Button variant="secondary" onClick={() => void navigate('/routines')}>
              Go to Train
            </Button>
          </div>
        ) : !online && !preview.data ? (
          <div className="p-5">
            <p className="text-sm text-warn">Opening a shared routine needs a connection</p>
          </div>
        ) : preview.isPending ? (
          <div className="p-5">
            <p role="status" className="text-sm text-ink-dim">Loading…</p>
          </div>
        ) : preview.error ? (
          <div className="p-5">
            <p role="alert" className="text-sm text-warn">{preview.error.message}</p>
          </div>
        ) : preview.data ? (
          <div className="p-5">
            <SharedRoutinePreview routine={preview.data} />
            {acceptError && (
              <p role="alert" className="mt-4 border-l-2 border-warn pl-3 text-sm text-warn">
                {acceptError}
              </p>
            )}
            {!online && (
              <p className="mt-4 text-sm text-warn">Opening a shared routine needs a connection</p>
            )}
          </div>
        ) : null}
      </div>

      {!dead && preview.data && (
        <footer className="sticky bottom-0 mt-auto border-t border-line bg-surface p-4 pb-[max(16px,env(safe-area-inset-bottom))]">
          <Button
            size="lg"
            className="w-full"
            disabled={busy || !online}
            onClick={() => void handleAccept()}
          >
            Add to my routines
          </Button>
        </footer>
      )}
    </div>
  )
}
