import { useId, useRef, useState, type RefObject } from 'react'
import { Link } from 'react-router'
import Button from '../../components/ui/Button'
import BottomSheet from '../../components/ui/BottomSheet'
import { formatIsoDay } from '../stats/dates'
import { TOUCH_MIN_CLASS } from '../../components/ui/touch'
import type { SymptomEntryRow, SymptomIssueRow } from './model'
import { useBrokenLinks } from './queries'
import { regionLabel } from './regions'
import { deleteSymptom, removeSymptomLink } from './writes'

type LinkKind = 'session' | 'exercise' | 'issue'
const LINKS: LinkKind[] = ['session', 'exercise', 'issue']

type Props = {
  entry: SymptomEntryRow
  issues: SymptomIssueRow[]
  waiting: boolean
  deleteReturnFocus?: RefObject<HTMLElement | null>
}

export default function DiaryEntry({ entry, issues, waiting, deleteReturnFocus }: Props) {
  const detailsId = useId()
  const more = useRef<HTMLButtonElement | null>(null)
  const menuFocus = useRef<HTMLElement | null>(null)
  const deleteOpened = useRef(false)
  const [menuOpen, setMenuOpen] = useState(false)
  const broken = useBrokenLinks(entry.id)
  const [error, setError] = useState<string | null>(null)
  const [confirming, setConfirming] = useState(false)
  const [deleting, setDeleting] = useState(false)
  const issueId = entry.issueId
  const issue = issues.find((row) => row.id === issueId)

  const removeLink = async (link: LinkKind) => {
    setError(null)
    try {
      await removeSymptomLink(entry.id, link)
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : 'Could not remove link.')
    }
  }

  const remove = async () => {
    if (deleting) return
    setError(null)
    setDeleting(true)
    try {
      menuFocus.current = deleteReturnFocus?.current ?? more.current
      await deleteSymptom(entry.id)
      setConfirming(false)
      setMenuOpen(false)
    } catch (cause) {
      menuFocus.current = more.current
      setError(cause instanceof Error ? cause.message : 'Could not delete symptom.')
    } finally {
      setDeleting(false)
    }
  }

  const label = `${regionLabel(entry.bodyRegion)} · ${formatIsoDay(entry.occurredOn)}`
  const close = () => { setMenuOpen(false); setConfirming(false) }
  return (
    <article className='border-b border-line bg-surface px-5 py-3'>
      <div className='flex items-start justify-between gap-3'>
        <Link className={`${TOUCH_MIN_CLASS} flex min-w-0 flex-1 items-start gap-3`} aria-label={`Edit ${label}`} aria-describedby={detailsId} to={`/stats/symptoms/${entry.id}`}>
          <span aria-hidden='true' className='inline-flex h-10 w-10 shrink-0 items-center justify-center border border-line-strong font-condensed text-[25px] font-bold tabular-nums'>{entry.severity}</span>
          <span id={detailsId} className='min-w-0'>
            <span className='block text-base font-semibold'>{regionLabel(entry.bodyRegion)}</span>{' '}
            <span className='block text-[13px] text-ink-dim'>Severity {entry.severity}/10</span>{' '}
            {entry.description != null && <span className='block whitespace-pre-wrap text-[13px]'>{entry.description}</span>}{' '}
            {issueId != null && <span className='block text-[13px] text-ink-dim'>{issue == null ? 'Deleted issue' : issue.title}</span>}
          </span>
        </Link>
        <Button variant='ghost' aria-label={`More for ${label}`} aria-haspopup='dialog' aria-expanded={menuOpen} disabled={deleting} onClick={(event) => { more.current = event.currentTarget; menuFocus.current = event.currentTarget; deleteOpened.current = false; setConfirming(false); setMenuOpen(true) }}>⋯</Button>
      </div>
      {waiting && (
        <div className='mt-2 border border-warn bg-raise p-3 text-sm'>
          <p className='font-medium text-warn'>Waiting for linked record</p>
          {LINKS.filter((link) => broken?.links.includes(link) === true).map((link) => (
            <div key={link} className='flex flex-wrap items-center gap-2'>
              <Button variant='secondary' onClick={() => void removeLink(link)}>
                Remove {link} link
              </Button>
              <Link
                className={`${TOUCH_MIN_CLASS} inline-flex items-center underline`}
                to={`/stats/symptoms/${entry.id}`}
              >
                Choose another {link}
              </Link>
            </div>
          ))}
          {broken?.status === 'not-accepted-yet' && (
            <p>
              The server has not accepted a linked record yet. Edit this entry to remove a link.
            </p>
          )}
        </div>
      )}
      {error != null && !menuOpen && <p role='alert' className='text-sm text-warn'>{error}</p>}
      {menuOpen && (
        <BottomSheet title={label} returnFocus={menuFocus} onClose={close}
          action={<Button variant='ghost' aria-label='Close' onClick={close}>×</Button>}>
          {error != null && <p role='alert' className='mb-3 text-sm text-warn'>{error}</p>}
          {!confirming ? (
            <div className='flex flex-col'>
              <Link className={`${TOUCH_MIN_CLASS} flex items-center border-b border-line py-3`} to={`/stats/symptoms/${entry.id}`}>Edit</Link>
              <Button autoFocus={deleteOpened.current} variant='ghost' className='text-left text-warn' onClick={() => { deleteOpened.current = true; setConfirming(true) }}>Delete symptom</Button>
            </div>
          ) : (
            <div className='border border-line bg-surface p-3 text-sm'>
              <p className='mb-2'>Delete this symptom?</p>
              <div className='flex gap-2'>
                <Button autoFocus variant='ghost' onClick={() => setConfirming(false)}>Keep</Button>
                <Button variant='secondary' disabled={deleting} onClick={() => void remove()}>Confirm delete</Button>
              </div>
            </div>
          )}
        </BottomSheet>
      )}
    </article>
  )
}
