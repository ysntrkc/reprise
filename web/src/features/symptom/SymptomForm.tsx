import { useState, type FormEvent } from 'react'
import { useLiveQuery } from 'dexie-react-hooks'
import Button from '../../components/ui/Button'
import Field from '../../components/ui/Field'
import { TOUCH_MIN_CLASS } from '../../components/ui/touch'
import { db } from '../../db/schema'
import { toIsoDate, todayIn } from '../stats/dates'
import {
  symptomEntryInput,
  symptomIssueInput,
  type SymptomEntryInput,
  type SymptomEntryRow,
} from './model'
import { useSymptomIssues } from './queries'
import { BODY_REGIONS, regionLabel } from './regions'
import { saveSymptom, saveSymptomWithNewIssue } from './writes'

type Props = {
  initial?: SymptomEntryRow
  prefill?: Partial<SymptomEntryInput>
  today?: string
  onSaved: (id: string) => void
  onCancel: () => void
  fullScreen?: boolean
}

// The draft holds the region as the select's own value: blank before a choice, or a region a newer
// release sent that this bundle does not know yet. symptomEntryInput validates it on submit.
type Draft = Omit<SymptomEntryInput, 'bodyRegion'> & { bodyRegion: string }

const CONTROL = TOUCH_MIN_CLASS +
  ' w-full rounded-control border border-line bg-surface px-3 text-ink'

export default function SymptomForm({
  initial,
  prefill,
  today = toIsoDate(todayIn(new Date())),
  onSaved,
  onCancel,
  fullScreen = false,
}: Props) {
  const existing = initial
  const [draft, setDraft] = useState<Draft>({
    id: initial?.id,
    version: initial?.version,
    occurredOn: prefill?.occurredOn ?? existing?.occurredOn ?? today,
    bodyRegion: prefill?.bodyRegion ?? existing?.bodyRegion ?? '',
    severity: prefill?.severity ?? existing?.severity ?? 0,
    description: prefill?.description ?? existing?.description ?? '',
    relatedSessionId: prefill?.relatedSessionId ?? existing?.relatedSessionId ?? null,
    relatedExerciseId: prefill?.relatedExerciseId ?? existing?.relatedExerciseId ?? null,
    customExerciseName: prefill?.customExerciseName ?? existing?.customExerciseName ?? null,
    issueId: prefill?.issueId ?? existing?.issueId ?? null,
  })
  const [issueChoice, setIssueChoice] = useState(prefill?.issueId ?? existing?.issueId ?? '')
  const [newTitle, setNewTitle] = useState('')
  const [newRegion, setNewRegion] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [saving, setSaving] = useState(false)
  const issues = useSymptomIssues()
  const sessions = useLiveQuery(() => db.workoutSessions.toArray(), [])
  const exercises = useLiveQuery(() => db.exercises.toArray(), [])

  const change = (patch: Partial<Draft>) =>
    setDraft((current) => ({ ...current, ...patch }))

  const submit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (saving) return
    setError(null)
    const parsed = symptomEntryInput.safeParse({
      ...draft,
      description: draft.description === '' ? null : draft.description,
      issueId: issueChoice === '' || issueChoice === 'new' ? null : issueChoice,
    })
    if (!parsed.success) {
      setError(parsed.error.issues[0]?.message ?? 'Check the symptom fields.')
      return
    }

    setSaving(true)
    try {
      if (issueChoice === 'new') {
        const issue = symptomIssueInput.safeParse({
          title: newTitle,
          bodyRegion: newRegion === '' ? null : newRegion,
          openedOn: parsed.data.occurredOn,
          resolvedOn: null,
        })
        if (!issue.success) {
          setError(issue.error.issues[0]?.message ?? 'Check the new issue.')
          return
        }
        const saved = await saveSymptomWithNewIssue(parsed.data, issue.data)
        onSaved(saved.symptomId)
      } else {
        onSaved(await saveSymptom(parsed.data))
      }
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : 'Could not save symptom.')
    } finally {
      setSaving(false)
    }
  }

  return (
    <form onSubmit={(event) => void submit(event)} className='flex flex-col gap-3'>
      <Field label='Date'>
        {({ id }) => (
          <input
            id={id}
            type='date'
            max={today}
            required
            value={draft.occurredOn}
            onChange={(event) => change({ occurredOn: event.target.value })}
            className={CONTROL}
          />
        )}
      </Field>
      <Field label='Body region'>
        {({ id }) => (
          <select
            id={id}
            required
            value={draft.bodyRegion}
            onChange={(event) => change({ bodyRegion: event.target.value })}
            className={CONTROL}
          >
            <option value=''>Choose a region</option>
            {draft.bodyRegion !== '' &&
              !(BODY_REGIONS as readonly string[]).includes(draft.bodyRegion) && (
              <option value={draft.bodyRegion}>{draft.bodyRegion}</option>
            )}
            {BODY_REGIONS.map((region) => (
              <option key={region} value={region}>{regionLabel(region)}</option>
            ))}
          </select>
        )}
      </Field>
      <Field label='Severity'>
        {({ id }) => (
          <>
            <div className='grid grid-cols-[56px_minmax(0,1fr)_56px] items-center border border-line-strong bg-ground'>
              <Button variant='ghost' size='lg' className='px-0! font-condensed text-[31px]' aria-label='Lower severity' disabled={saving} aria-disabled={draft.severity <= 0} onClick={() => change({ severity: Math.max(0, Math.min(10, draft.severity - 1)) })}>−</Button>
              <div className='grid justify-items-center'>
                <input id={id} type='number' inputMode='numeric' min={0} max={10} step={1} required
                  value={draft.severity} onChange={(event) => change({ severity: Number(event.target.value) })}
                  className='min-h-14 w-20 bg-transparent text-center font-condensed text-[49px] leading-none font-bold tabular-nums text-ink' />
                <span className='pb-1 font-condensed text-[13px] uppercase text-ink-dim'>of 10</span>
              </div>
              <Button variant='ghost' size='lg' className='px-0! font-condensed text-[31px]' aria-label='Raise severity' disabled={saving} aria-disabled={draft.severity >= 10} onClick={() => change({ severity: Math.max(0, Math.min(10, draft.severity + 1)) })}>+</Button>
            </div>
            <div aria-hidden='true' className='flex justify-between text-xs text-ink-dim'><span>0 none</span><span>10 worst</span></div>
          </>
        )}
      </Field>
      <Field label='Description'>
        {({ id }) => (
          <textarea
            id={id}
            maxLength={2000}
            value={draft.description ?? ''}
            onChange={(event) => change({ description: event.target.value || null })}
            className={CONTROL + ' min-h-24 p-3'}
          />
        )}
      </Field>
      <h2 className='mt-1 text-xs uppercase tracking-widest text-ink-dim'>Links · optional</h2>
      <Field label='Session'>
        {({ id }) => (
          <select
            id={id}
            value={draft.relatedSessionId ?? ''}
            onChange={(event) => change({ relatedSessionId: event.target.value || null })}
            className={CONTROL}
          >
            <option value=''>None</option>
            {draft.relatedSessionId != null &&
              !sessions?.some((row) => row.id === draft.relatedSessionId) && (
                <option value={draft.relatedSessionId}>Previously linked session</option>
              )}
            {sessions?.map((row) => (
              <option key={row.id} value={row.id}>
                {typeof row.data.performedOn === 'string' ? row.data.performedOn : row.id}
              </option>
            ))}
          </select>
        )}
      </Field>
      <Field label='Exercise'>
        {({ id }) => (
          <select
            id={id}
            value={draft.relatedExerciseId ?? ''}
            disabled={draft.customExerciseName != null && draft.customExerciseName !== ''}
            onChange={(event) => change({
              relatedExerciseId: event.target.value || null,
              customExerciseName: null,
            })}
            className={CONTROL}
          >
            <option value=''>None</option>
            {draft.relatedExerciseId != null &&
              !exercises?.some((row) => row.id === draft.relatedExerciseId) && (
                <option value={draft.relatedExerciseId}>Previously linked exercise</option>
              )}
            {exercises?.map((row) => (
              <option key={row.id} value={row.id}>
                {typeof row.data.name === 'string' ? row.data.name : row.id}
              </option>
            ))}
          </select>
        )}
      </Field>
      <Field label='Exercise name'>
        {({ id }) => (
          <input
            id={id}
            maxLength={120}
            value={draft.customExerciseName ?? ''}
            disabled={draft.relatedExerciseId != null}
            onChange={(event) => change({ customExerciseName: event.target.value || null })}
            className={CONTROL}
          />
        )}
      </Field>
      <Field label='Issue'>
        {({ id }) => (
          <select
            id={id}
            value={issueChoice}
            onChange={(event) => setIssueChoice(event.target.value)}
            className={CONTROL}
          >
            <option value=''>None</option>
            {issueChoice !== '' && issueChoice !== 'new' &&
              !issues?.some((row) => row.id === issueChoice) && (
                <option value={issueChoice}>Deleted issue</option>
              )}
            {/* Resolved issues are not offered, except the one this entry already links. */}
            {issues
              ?.filter((row) => row.resolvedOn == null || row.id === issueChoice)
              .map((row) => (
                <option key={row.id} value={row.id}>{row.title}</option>
              ))}
            <option value='new'>New issue</option>
          </select>
        )}
      </Field>
      {issueChoice === 'new' && (
        <>
          <Field label='New issue title'>
            {({ id }) => (
              <input
                id={id}
                required
                maxLength={80}
                value={newTitle}
                onChange={(event) => setNewTitle(event.target.value)}
                className={CONTROL}
              />
            )}
          </Field>
          <Field label='New issue region'>
            {({ id }) => (
              <select
                id={id}
                value={newRegion}
                onChange={(event) => setNewRegion(event.target.value)}
                className={CONTROL}
              >
                <option value=''>No region</option>
                {BODY_REGIONS.map((region) => (
                  <option key={region} value={region}>{regionLabel(region)}</option>
                ))}
              </select>
            )}
          </Field>
        </>
      )}
      {error != null && <p role='alert' className='text-sm text-warn'>{error}</p>}
      <footer className={fullScreen ? 'fixed inset-x-0 bottom-0 z-40 flex gap-2 border-t border-line bg-ground px-5 pt-3 pb-[max(16px,env(safe-area-inset-bottom))]' : 'flex gap-2'}>
        <Button variant='secondary' size='lg' onClick={onCancel}>Cancel</Button>
        <Button type='submit' size='lg' className='flex-1' disabled={saving}>Save symptom</Button>
      </footer>
    </form>
  )
}
