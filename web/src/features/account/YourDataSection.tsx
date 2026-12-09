import { useState } from 'react'
import type { ApiClient } from '../../api/client'
import { api } from '../../api/instance'
import { requireOnline } from '../../api/offline'
import { TOUCH_MIN_CLASS } from '../../components/ui/touch'
import { NEEDS_CONNECTION, saveBlob } from '../export/download'
import DeletionControl from './DeletionControl'

type Props = {
  apiClient?: ApiClient
  save?: typeof saveBlob
}

export default function YourDataSection({ apiClient = api, save = saveBlob }: Props) {
  const [pending, setPending] = useState(false)
  const [error, setError] = useState<string | null>(null)

  const downloadArchive = async () => {
    setPending(true)
    setError(null)
    try {
      requireOnline(NEEDS_CONNECTION)
      const result = await apiClient.download('/export/archive')
      save(result.blob, result.filename ?? 'reprise-archive.zip')
    } catch (cause) {
      // A clause, not a sentence: it is rendered after "The download did not complete: ".
      setError(cause instanceof Error ? cause.message : 'the reason was not reported')
    } finally {
      setPending(false)
    }
  }

  const buttonClass =
    TOUCH_MIN_CLASS +
    ' inline-flex items-center justify-center self-start ' +
    'rounded-control border border-line-strong px-4 font-semibold text-ink disabled:opacity-60'

  return (
    <section className="mb-6">
      <h2 className="mb-3 font-condensed text-[13px] font-semibold uppercase tracking-widest text-ink-dim">Your data</h2>
      <p className="mb-3 text-xs text-ink-dim">
        Download a single archive containing all your personal data.
      </p>
      <button
        type="button"
        disabled={pending}
        onClick={() => void downloadArchive()}
        className={buttonClass}
      >
        {pending ? 'Downloading…' : 'Download all my data'}
      </button>
      {error !== null && (
        <p role="alert" className="mt-2 text-xs font-medium text-warn">
          The download did not complete: {error}
        </p>
      )}
      <div className="mt-7 border-t border-line pt-4">
        <h2 className="mb-3 font-condensed text-[13px] font-semibold uppercase tracking-widest text-ink-dim">Delete account</h2>
        <DeletionControl apiClient={apiClient} />
      </div>
    </section>
  )
}
