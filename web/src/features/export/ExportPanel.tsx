import { useState, type FormEvent } from 'react'
import type { ApiClient } from '../../api/client'
import { api } from '../../api/instance'
import Button from '../../components/ui/Button'
import Field from '../../components/ui/Field'
import { TOUCH_MIN_CLASS } from '../../components/ui/touch'
import {
  availableExportFormats,
  EXPORT_PROFILES,
  EXPORT_RESOURCES,
  fallbackFilename,
  requestExport,
  saveBlob,
  type ExportFormat,
  type ExportProfile,
  type ExportResource,
} from './download'

type Props = {
  apiClient?: ApiClient
  save?: typeof saveBlob
  primary?: boolean
}

const SEGMENT_CLASS = "flex-1 border-l border-line px-2 text-sm first:border-l-0 aria-pressed:bg-accent-tint aria-pressed:text-ink aria-pressed:shadow-[inset_0_-2px_0_var(--color-accent)]"

const RESOURCE_LABELS: Record<ExportResource, string> = {
  sessions: 'Sessions',
  measurements: 'Measurements',
  symptoms: 'Symptoms',
}

export default function ExportPanel({ apiClient = api, save = saveBlob, primary = true }: Props) {
  const [resource, setResource] = useState<ExportResource>('sessions')
  const [format, setFormat] = useState<ExportFormat>('CSV')
  const [profile, setProfile] = useState<ExportProfile>('FULL')
  const [from, setFrom] = useState('')
  const [to, setTo] = useState('')
  const [pending, setPending] = useState(false)
  const [error, setError] = useState<string | null>(null)

  const handleResourceChange = (nextResource: ExportResource) => {
    setResource(nextResource)
    if (!availableExportFormats(nextResource).includes(format)) {
      setFormat('CSV')
    }
  }

  const download = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    setPending(true)
    setError(null)
    try {
      const result = await requestExport(apiClient, { resource, format, profile, from, to })
      save(result.blob, result.filename ?? fallbackFilename(resource, format))
    } catch (cause) {
      // A clause, not a sentence: it is rendered after "The download did not complete: ".
      setError(cause instanceof Error ? cause.message : 'the reason was not reported')
    } finally {
      setPending(false)
    }
  }

  const controlClass =
    TOUCH_MIN_CLASS + ' rounded-control border border-line bg-surface px-2 text-sm text-ink'
  const formats = availableExportFormats(resource)
  return (
    <section className="mb-6">
      <h2 className="mb-3 font-condensed text-[13px] font-semibold uppercase tracking-widest text-ink-dim">Export training history</h2>
      <form onSubmit={(event) => void download(event)} className="flex flex-col gap-3">
        <div role="group" aria-label="Resource" className="flex flex-col gap-1">
          <span className="font-condensed text-[13px] font-semibold uppercase tracking-widest text-ink-dim">Resource</span>
          <div className="flex border border-line-strong">
            {EXPORT_RESOURCES.map((value) => (
              <Button key={value} variant="ghost" aria-pressed={resource === value} onClick={() => handleResourceChange(value)}
                className={SEGMENT_CLASS}>{RESOURCE_LABELS[value]}</Button>
            ))}
          </div>
        </div>
        <div role="group" aria-label="Format" className="flex flex-col gap-1">
          <span className="font-condensed text-[13px] font-semibold uppercase tracking-widest text-ink-dim">Format</span>
          <div className="flex border border-line-strong">
            {formats.map((value) => (
              <Button key={value} variant="ghost" aria-pressed={format === value} onClick={() => setFormat(value)}
                className={SEGMENT_CLASS}>{value}</Button>
            ))}
          </div>
        </div>
        {resource === 'sessions' && format !== 'PDF' && (
          <div role="group" aria-label="Profile" className="flex flex-col gap-1">
            <span className="font-condensed text-[13px] font-semibold uppercase tracking-widest text-ink-dim">Profile</span>
            <div className="flex border border-line-strong">
              {EXPORT_PROFILES.map((value) => (
                <Button key={value} variant="ghost" aria-pressed={profile === value} onClick={() => setProfile(value)}
                  className={SEGMENT_CLASS}>{value === 'FULL' ? 'Full' : 'Summary'}</Button>
              ))}
            </div>
          </div>
        )}

        <div className="grid grid-cols-2 gap-3">
          <Field label="From">{({ id }) => (
            <input id={id} type="date" value={from} onChange={(event) => setFrom(event.target.value)} className={controlClass} />
          )}</Field>
          <Field label="To">{({ id }) => (
            <input id={id} type="date" value={to} onChange={(event) => setTo(event.target.value)} className={controlClass} />
          )}</Field>
        </div>

        <Button type="submit" size={primary ? 'lg' : 'md'} variant={primary ? 'primary' : 'secondary'} disabled={pending}>
          {pending ? 'Downloading…' : 'Download history'}
        </Button>
      </form>
      {error !== null && (
        <p role="alert" className="mt-2 text-xs font-medium text-warn">
          The download did not complete: {error}
        </p>
      )}
    </section>
  )
}
