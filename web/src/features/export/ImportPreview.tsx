import { useEffect, useRef, useState, type ChangeEvent, type FormEvent } from 'react'
import type { ApiClient } from '../../api/client'
import { api } from '../../api/instance'
import Button from '../../components/ui/Button'
import { TOUCH_MIN_CLASS } from '../../components/ui/touch'
import { db } from '../../db/schema'
import { pullAfterWrite } from '../../db/sync'
import ColumnMapStep from './ColumnMapStep'
import {
  confirm as confirmImport,
  preview as previewImport,
  type ColumnMap,
  type ImportColumn,
  type ImportDecision,
  type ImportPreviewResponse,
  type ImportResultResponse,
} from './importClient'
import {
  requestSessionTemplate,
  saveBlob,
  type SessionTemplateFormat,
} from './download'

type Props = {
  apiClient?: ApiClient
  onReadyChange?: (ready: boolean) => void
}

function errorMessage(cause: unknown): string {
  return cause instanceof Error ? cause.message : 'the reason was not reported'
}

/**
 * `confidence` is `word_similarity`'s own return value — a fraction of one, not a percentage
 * (`ExerciseSuggestionRepository`). Shown as a percentage because "0.62" beside an exercise name
 * asks the reader to know that; "62%" does not.
 */
function asPercentage(confidence: number): string {
  return `${Math.round(confidence * 100)}%`
}

export default function ImportPreview({ apiClient = api, onReadyChange }: Props) {
  const [preview, setPreview] = useState<ImportPreviewResponse | null>(null)
  const [decisions, setDecisions] = useState<Array<ImportDecision | undefined>>([])
  const [result, setResult] = useState<ImportResultResponse | null>(null)
  const [previewing, setPreviewing] = useState(false)
  const [importing, setImporting] = useState(false)
  const [error, setError] = useState<string | null>(null)
  // The file stays in hand so the map step can post it again; non-null `mapping` is the map step.
  const [file, setFile] = useState<File | null>(null)
  const [mapping, setMapping] = useState<ImportColumn[] | null>(null)
  const fileInput = useRef<HTMLInputElement>(null)
  // A mapped preview replaces the map and its focused Preview button; focus follows to the summary.
  const summary = useRef<HTMLParagraphElement>(null)
  const focusSummary = useRef(false)
  useEffect(() => {
    if (preview === null || !focusSummary.current) return
    focusSummary.current = false
    summary.current?.focus()
  }, [preview])

  const showPreview = (next: ImportPreviewResponse) => {
    if (next.needsColumnMap === true && (next.columns?.length ?? 0) > 0) {
      setMapping(next.columns ?? [])
      return
    }
    setMapping(null)
    setPreview(next)
    setDecisions(next.unresolvedNames.map(() => undefined))
  }

  const chooseFile = async (event: ChangeEvent<HTMLInputElement>) => {
    // Captured before the await: the branch below clears it so that re-choosing the SAME file
    // fires a fresh change event. A file input left populated fires nothing when the identical
    // file is picked again, and a user retrying after a failed preview sees a panel doing nothing.
    const input = event.target
    const file = input.files?.[0]
    setPreview(null)
    setDecisions([])
    setResult(null)
    setError(null)
    setMapping(null)
    setFile(file ?? null)
    if (file === undefined) return

    setPreviewing(true)
    try {
      showPreview(await previewImport(apiClient, file))
    } catch (cause) {
      setError(`The file could not be previewed: ${errorMessage(cause)}`)
      input.value = ''
    } finally {
      setPreviewing(false)
    }
  }

  /** Posts the chosen file again with the user's column map; a refusal leaves the map open. */
  const previewWithMap = async (map: ColumnMap) => {
    if (file === null) return
    setError(null)
    setPreviewing(true)
    try {
      const next = await previewImport(apiClient, file, map)
      focusSummary.current = true
      showPreview(next)
    } catch (cause) {
      setError(`The file could not be previewed: ${errorMessage(cause)}`)
    } finally {
      setPreviewing(false)
    }
  }

  const editMap = () => {
    setMapping(preview?.columns ?? [])
    setPreview(null)
    setDecisions([])
    setResult(null)
    setError(null)
  }

  const abandonMap = () => {
    setMapping(null)
    setFile(null)
    setError(null)
    // Emptied for the same reason as a failed preview: re-choosing this file must fire a change.
    if (fileInput.current !== null) fileInput.current.value = ''
  }

  // A finished import is final: foreign rows carry no session ids, so confirming the same preview
  // again would create every session a second time. A new import starts from the file picker.
  const chooseDecision = (index: number, decision: ImportDecision) => {
    if (result !== null) return
    setDecisions((current) => current.map((value, at) => (at === index ? decision : value)))
  }

  const downloadTemplate = async (format: SessionTemplateFormat) => {
    setError(null)
    try {
      const response = await requestSessionTemplate(apiClient, format)
      saveBlob(
        response.blob,
        response.filename ?? `reprise-session-template.${format.toLowerCase()}`,
      )
    } catch (cause) {
      setError(`The template could not be downloaded: ${errorMessage(cause)}`)
    }
  }

  const submit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (preview === null || decisions.some((decision) => decision === undefined)) return

    setImporting(true)
    setError(null)
    setResult(null)
    try {
      const imported = await confirmImport(apiClient, preview.rows, decisions as ImportDecision[])
      // The confirm wrote sessions only on the server. Await the feed before reporting completion
      // so History's Dexie read sees them; a pull failure is recorded by pullAfterWrite and is not
      // misreported as an import failure whose retry could duplicate server-side work.
      await pullAfterWrite(db, apiClient).catch(() => {})
      setResult(imported)
    } catch (cause) {
      setError(`The import did not complete: ${errorMessage(cause)}`)
    } finally {
      setImporting(false)
    }
  }

  const hasUnansweredNames = decisions.some((decision) => decision === undefined)
  const hasRows = preview !== null && preview.rows.length > 0

  const ready = hasRows && !hasUnansweredNames && result === null
  useEffect(() => { onReadyChange?.(ready) }, [onReadyChange, ready])

  return (
    <section className="mb-6">
      <h2 className="mb-3 font-condensed text-[13px] font-semibold uppercase tracking-widest text-ink-dim">Import training history</h2>
      <div className="mb-3 text-xs text-ink-dim">
        <p className="flex flex-wrap gap-x-3 gap-y-1">
          <button
            type="button"
            onClick={() => void downloadTemplate('CSV')}
            className={`${TOUCH_MIN_CLASS} inline-flex items-center border border-line-strong px-3 text-sm font-semibold text-ink`}
          >
            Download CSV template
          </button>
          <button
            type="button"
            onClick={() => void downloadTemplate('JSON')}
            className={`${TOUCH_MIN_CLASS} inline-flex items-center border border-line-strong px-3 text-sm font-semibold text-ink`}
          >
            Download JSON template
          </button>
        </p>
        <p>
          The file may also be a foreign export; recognised columns are matched by name.
        </p>
      </div>
      <label className="flex flex-col gap-1 text-xs text-ink-dim">
        History file
        <input
          ref={fileInput}
          type="file"
          accept=".csv,.json"
          disabled={previewing || importing}
          onChange={(event) => void chooseFile(event)}
          className={`${TOUCH_MIN_CLASS} rounded-control border border-line bg-surface px-2 py-2 text-sm text-ink disabled:opacity-60`}
        />
      </label>

      {previewing && <p className="mt-2 text-xs text-ink-dim">Previewing…</p>}

      {mapping !== null && file !== null && (
        <ColumnMapStep
          fileName={file.name}
          columns={mapping}
          busy={previewing}
          onPreview={(map) => void previewWithMap(map)}
          onCancel={abandonMap}
        />
      )}

      {preview !== null && (
        <form onSubmit={(event) => void submit(event)} className="mt-3 flex flex-col gap-3">
          <div className="text-sm text-ink">
            <p ref={summary} tabIndex={-1}>{preview.profile} file · {preview.rowCount} rows</p>
            {(preview.columns?.length ?? 0) > 0 && result === null && (
              <Button variant="secondary" onClick={editMap} disabled={importing} className="mt-2">
                Edit column map
              </Button>
            )}
            {preview.foreign && (
              <div className="mt-1 text-xs text-ink-dim">
                <p>Mapped columns: {preview.mappedColumns.join(', ') || 'None'}</p>
                <p>Ignored columns: {preview.ignoredColumns.join(', ') || 'None'}</p>
              </div>
            )}
          </div>

          {preview.problems.length > 0 && (
            <div className="rounded-strip border border-warn bg-surface p-2 text-xs text-ink">
              <p className="font-medium">Problems found</p>
              <ul className="mt-1 list-disc pl-5">
                {preview.problems.map((problem, index) => (
                  <li key={`${problem.line}-${index}`}>Line {problem.line}: {problem.message}</li>
                ))}
              </ul>
            </div>
          )}

          {(preview.notices?.length ?? 0) > 0 && (
            <div className="rounded-strip border border-line bg-surface p-2 text-xs text-ink-dim">
              <p className="font-medium">What the import will do</p>
              <ul className="mt-1 list-disc pl-5">
                {(preview.notices ?? []).map((notice, index) => (
                  <li key={`${notice.performedOn ?? 'file'}-${index}`}>
                    {notice.performedOn ? `${notice.performedOn}: ` : ''}
                    {notice.message}
                  </li>
                ))}
              </ul>
            </div>
          )}

          {preview.unresolvedNames.map((unresolved, index) => (
            <fieldset
              key={`${unresolved.name}-${index}`}
              className="rounded-strip border border-line p-2"
            >
              <legend className="px-1 text-sm font-medium text-ink">{unresolved.name}</legend>
              <div className="flex flex-col gap-1">
                {unresolved.suggestions.map((suggestion) => (
                  <label
                    key={suggestion.exerciseId}
                    className={`${TOUCH_MIN_CLASS} flex items-center gap-2 rounded-control px-2 text-sm text-ink`}
                  >
                    <input
                      type="radio"
                      className="size-[22px] accent-accent"
                      name={`import-decision-${index}`}
                      aria-label={`Link ${unresolved.name} to ${suggestion.name}`}
                      checked={
                        decisions[index]?.action === 'LINK' &&
                        decisions[index].exerciseId === suggestion.exerciseId
                      }
                      onChange={() =>
                        chooseDecision(index, {
                          name: unresolved.name,
                          action: 'LINK',
                          exerciseId: suggestion.exerciseId,
                        })
                      }
                    />
                    Link to {suggestion.name} ({asPercentage(suggestion.confidence)} match)
                  </label>
                ))}
                <label className={`${TOUCH_MIN_CLASS} flex items-center gap-2 rounded-control px-2 text-sm text-ink`}>
                  <input
                    type="radio"
                      className="size-[22px] accent-accent"
                    name={`import-decision-${index}`}
                    aria-label={`Create ${unresolved.name} as a custom exercise`}
                    checked={decisions[index]?.action === 'CREATE'}
                    onChange={() =>
                      chooseDecision(index, { name: unresolved.name, action: 'CREATE' })
                    }
                  />
                  Create as a custom exercise
                </label>
                <label className={`${TOUCH_MIN_CLASS} flex items-center gap-2 rounded-control px-2 text-sm text-ink`}>
                  <input
                    type="radio"
                      className="size-[22px] accent-accent"
                    name={`import-decision-${index}`}
                    aria-label={`Skip ${unresolved.name}`}
                    checked={decisions[index]?.action === 'SKIP'}
                    onChange={() =>
                      chooseDecision(index, { name: unresolved.name, action: 'SKIP' })
                    }
                  />
                  Skip
                </label>
              </div>
            </fieldset>
          ))}

          {hasUnansweredNames && (
            <p className="text-xs text-ink-dim">
              Choose what to do with every unresolved exercise name.
            </p>
          )}
          {!hasRows && <p className="text-xs text-ink-dim">There are no rows to import.</p>}
          <Button
            size={ready ? 'lg' : 'md'}
            variant={ready ? 'primary' : 'secondary'}
            type="submit"
            disabled={importing || hasUnansweredNames || !hasRows || result !== null}
            className="w-full"
          >
            {importing ? 'Importing…' : 'Import history'}
          </Button>
        </form>
      )}

      {error !== null && (
        <p role="alert" className="mt-2 text-xs font-medium text-warn">{error}</p>
      )}
      {result !== null && (
        <p role="status" className="mt-3 border border-line bg-surface p-3 text-sm font-semibold text-ink">
          Created {result.created} · Updated {result.updated} · Skipped {result.skipped}
        </p>
      )}
    </section>
  )
}
