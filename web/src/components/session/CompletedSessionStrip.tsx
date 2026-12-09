import { formatTime } from '../../features/stats/dates'
import { TOUCH_MIN_CLASS } from '../ui/touch'

type Props = { completedAt: string | null; canReopen: boolean; onReopen: () => void }

export default function CompletedSessionStrip({ completedAt, canReopen, onReopen }: Props) {
  return <div className="flex items-center justify-between border border-line p-3 text-sm text-ink-dim">
    <span>{completedAt == null ? 'Completed' : `Completed ${formatTime(Date.parse(completedAt))}`}</span>
    {canReopen && <button type="button" className={`${TOUCH_MIN_CLASS} px-3`} onClick={onReopen}>Reopen</button>}
  </div>
}
