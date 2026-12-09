import { useRef, useState } from 'react'
import { Link } from 'react-router'
import RangeControl from '../components/stats/RangeControl'
import Button from '../components/ui/Button'
import BottomSheet from '../components/ui/BottomSheet'
import { TOUCH_MIN_CLASS } from '../components/ui/touch'
import { formatIsoDay, toIsoDate, todayIn } from '../features/stats/dates'
import { DEFAULT_RANGE, queryBounds, type StatsRange } from '../features/stats/range'
import DiaryEntry from '../features/symptom/DiaryEntry'
import { entriesInRange, groupsOf } from '../features/symptom/diary'
import {
  useSymptomEntries,
  useSymptomIssues,
  useWaitingSymptomIds,
} from '../features/symptom/queries'
import { BODY_REGIONS, regionLabel } from '../features/symptom/regions'
import SeverityChart from '../features/symptom/SeverityChart'
import { deleteIssue, setIssueResolved } from '../features/symptom/writes'

const ADD_SYMPTOM_CLASS = `${TOUCH_MIN_CLASS} ` +
  'inline-flex items-center rounded-control bg-accent-bg px-3 text-accent-ink'

export default function SymptomDiaryPage() {
  const pickerFocus = useRef<HTMLButtonElement | null>(null)
  const heading = useRef<HTMLHeadingElement | null>(null)
  const issueFocus = useRef<HTMLElement | null>(null)
  const issueTrigger = useRef<HTMLButtonElement | null>(null)
  const deleteOpened = useRef(false)
  const [picker, setPicker] = useState<'region' | 'issue' | null>(null)
  const [menuIssueId, setMenuIssueId] = useState<string | null>(null)
  const [region, setRegion] = useState('')
  const [issueId, setIssueId] = useState('')
  const [range, setRange] = useState<StatsRange>(DEFAULT_RANGE)
  const [error, setError] = useState<string | null>(null)
  const [confirmingIssueId, setConfirmingIssueId] = useState<string | null>(null)
  const [deleting, setDeleting] = useState(false)
  const entries = useSymptomEntries({
    region: region || undefined,
    issueId: issueId || undefined,
  })
  const issues = useSymptomIssues()
  const waiting = useWaitingSymptomIds()
  const open = issues?.filter((issue) => issue.resolvedOn == null) ?? []
  const resolved = issues?.filter((issue) => issue.resolvedOn != null) ?? []

  const bounds = queryBounds(range, todayIn(new Date()))
  const rangeEntries = entriesInRange(entries ?? [], bounds)

  const act = async (operation: () => Promise<void>) => {
    setError(null)
    try {
      await operation()
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : 'Could not update issue.')
    }
  }

  const removeIssue = async (id: string) => {
    if (deleting) return
    setError(null)
    setDeleting(true)
    try {
      issueFocus.current = heading.current
      await deleteIssue(id)
      setConfirmingIssueId(null)
      setMenuIssueId(null)
    } catch (cause) {
      issueFocus.current = issueTrigger.current
      setError(cause instanceof Error ? cause.message : 'Could not update issue.')
    } finally {
      setDeleting(false)
    }
  }

  const menuIssue = issues?.find((issue) => issue.id === menuIssueId)
  const closeIssue = () => { setMenuIssueId(null); setConfirmingIssueId(null) }
  const chooseRegion = (value: string) => {
    setRegion(value)
    if (value === '') setRange(DEFAULT_RANGE)
    setPicker(null)
  }
  const pickerOptions = picker === 'region'
    ? [{ value: '', label: 'All regions' }, ...BODY_REGIONS.map((value) => ({ value, label: regionLabel(value) }))]
    : [{ value: '', label: 'All issues' }, ...(issues ?? []).map((issue) => ({ value: issue.id, label: issue.title }))]
  const selectedFilter = picker === 'region' ? region : issueId
  const chooseFilter = (value: string) => {
    if (picker === 'region') chooseRegion(value)
    else { setIssueId(value); setPicker(null) }
  }
  const issueRow = (issue: NonNullable<typeof issues>[number]) => (
    <li key={issue.id} className='flex items-center justify-between gap-2 border-b border-line bg-surface px-5 py-3'>
      <span className='min-w-0 flex-1'>
        <span className='block text-base font-semibold'>{issue.title}</span>
        {issue.bodyRegion != null && <span className='block text-[13px] text-ink-dim'>{regionLabel(issue.bodyRegion)}</span>}
      </span>
      <Button variant='secondary' className='px-2 text-sm' disabled={deleting}
        onClick={() => void act(() => setIssueResolved(issue.id, issue.resolvedOn == null ? toIsoDate(todayIn(new Date())) : null))}>
        {issue.resolvedOn == null ? 'Close issue' : 'Reopen issue'}
      </Button>
      <Button variant='ghost' className='px-2' aria-label={`More for ${issue.title}`} aria-haspopup='dialog' aria-expanded={menuIssueId === issue.id} disabled={deleting}
        onClick={(event) => { issueFocus.current = event.currentTarget; issueTrigger.current = event.currentTarget; deleteOpened.current = false; setConfirmingIssueId(null); setMenuIssueId(issue.id) }}>⋯</Button>
    </li>
  )

  return (
    <main className='px-5 py-4'>
      <div className='mb-4 flex items-center justify-between gap-2'>
        <h1 ref={heading} tabIndex={-1} className='font-condensed text-[31px] font-bold'>Symptom diary</h1>
        <Link className={`${ADD_SYMPTOM_CLASS} shrink-0 text-sm font-semibold`} to='/stats/symptoms/new'>Add symptom</Link>
      </div>
      {error != null && menuIssue == null && <p role='alert' className='mb-3 border border-warn bg-surface p-3 text-sm text-warn'>{error}</p>}
      <section aria-label='Open issues' className='mb-4'>
        <div className='mb-2 flex items-center justify-between'><h2 className='text-xs uppercase tracking-widest text-ink-dim'>Open issues</h2><span className='font-condensed text-sm text-ink-dim'>{open.length}</span></div>
        <ul className='-mx-5 border-t border-line'>{open.map(issueRow)}</ul>
      </section>
      {resolved.length > 0 && (
        <details className='mb-4'>
          <summary className={`${TOUCH_MIN_CLASS} cursor-pointer text-sm text-ink-dim`}><span>Resolved issues</span> ({resolved.length})</summary>
          <ul className='-mx-5 border-t border-line opacity-80'>{resolved.map(issueRow)}</ul>
        </details>
      )}
      <div className='mb-3 flex items-center justify-between'><h2 className='text-xs uppercase tracking-widest text-ink-dim'>Entries</h2><span className='font-condensed text-sm text-ink-dim'>{rangeEntries.length}</span></div>
      <div className='mb-4 flex flex-wrap gap-2'>
        <Button variant='secondary' aria-label='Filter by region' aria-haspopup='dialog' aria-expanded={picker === 'region'}
          onClick={(event) => { pickerFocus.current = event.currentTarget; setPicker('region') }}>Region: {region === '' ? 'All' : regionLabel(region)} ▾</Button>
        <Button variant='secondary' aria-label='Filter by issue' aria-haspopup='dialog' aria-expanded={picker === 'issue'}
          onClick={(event) => { pickerFocus.current = event.currentTarget; setPicker('issue') }}>Issue: {issueId === '' ? 'All' : issues?.find((issue) => issue.id === issueId)?.title ?? 'Deleted issue'} ▾</Button>
      </div>
      {region !== '' && <div className='mb-4'><RangeControl range={range} onChange={setRange} /><SeverityChart entries={rangeEntries} /></div>}
      {region === '' && entries?.length === 0 && <p className='border border-dashed border-line p-4 text-sm text-ink-dim'>No symptoms recorded yet.</p>}
      {groupsOf(rangeEntries).map(([date, group]) => (
        <section key={date} className='mb-4'>
          <h2 className='mb-2 font-condensed text-sm font-semibold uppercase tracking-wider text-ink-dim'>{formatIsoDay(date)}</h2>
          <div className='-mx-5 border-t border-line'>
            {group.map((entry) => <DiaryEntry key={entry.id} entry={entry} issues={issues ?? []} waiting={waiting.has(entry.id)} deleteReturnFocus={heading} />)}
          </div>
        </section>
      ))}
      {picker !== null && (
        <BottomSheet title={picker === 'region' ? 'Body region' : 'Issue'} ariaLabel={`Filter by ${picker}`} maxHeight='70dvh' returnFocus={pickerFocus} onClose={() => setPicker(null)}
          action={<Button variant='ghost' aria-label='Close' onClick={() => setPicker(null)}>×</Button>}>
          <ul className='-mx-5 border-t border-line'>
            {pickerOptions.map((option) => (
              <li key={option.value}><Button variant='ghost' className='flex w-full items-center justify-between border-b border-line px-5 py-3 text-left text-ink' aria-pressed={selectedFilter === option.value}
                onClick={() => chooseFilter(option.value)}>{option.label}{selectedFilter === option.value && <span aria-hidden='true'>✓</span>}</Button></li>
            ))}
          </ul>
        </BottomSheet>
      )}
      {menuIssue != null && (
        <BottomSheet title={menuIssue.title} returnFocus={issueFocus} onClose={closeIssue}
          action={<Button variant='ghost' aria-label='Close' onClick={closeIssue}>×</Button>}>
          {error != null && <p role='alert' className='mb-3 text-sm text-warn'>{error}</p>}
          {confirmingIssueId !== menuIssue.id ? <Button autoFocus={deleteOpened.current} variant='ghost' className='w-full text-left text-warn' onClick={() => { deleteOpened.current = true; setConfirmingIssueId(menuIssue.id) }}>Delete issue</Button> : (
            <div className='border border-line bg-surface p-3 text-sm'>
              <p className='mb-2'>Delete this issue?</p>
              <div className='flex gap-2'>
                <Button autoFocus variant='ghost' onClick={() => setConfirmingIssueId(null)}>Keep</Button>
                <Button variant='secondary' disabled={deleting} onClick={() => void removeIssue(menuIssue.id)}>Confirm delete</Button>
              </div>
            </div>
          )}
        </BottomSheet>
      )}
    </main>
  )
}
