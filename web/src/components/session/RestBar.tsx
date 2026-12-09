import { formatTimerDuration } from '../../features/stats/format'
import type { RestTimer } from '../../features/session/hooks/useRestTimer'
import { unlockRestSound } from '../../features/session/restSound'
import { TOUCH_MIN_CLASS } from '../ui/touch'

export function RestProgress({ timer }: { timer: RestTimer }) {
  return <div role="progressbar" aria-label="Rest remaining" aria-valuemin={0} aria-valuemax={timer.total} aria-valuenow={timer.remaining}
    className="h-0.5 w-full bg-line"><div className="h-full bg-accent" style={{ width: `${timer.total > 0 ? Math.min(100, timer.remaining / timer.total * 100) : 0}%` }} /></div>
}

export default function RestBar({ timer, next, onOpen }: { timer: RestTimer; next: string | null; onOpen: (button: HTMLButtonElement) => void }) {
  if (!timer.active) return null
  const ended = timer.remaining === 0
  return <div className="border-t border-line bg-surface pb-[max(10px,env(safe-area-inset-bottom))]">
    <RestProgress timer={timer} />
    <div className="flex items-center gap-2 px-5 pt-2">
      <button type="button" onClick={(event) => { unlockRestSound(); onOpen(event.currentTarget) }} className={`${TOUCH_MIN_CLASS} min-w-0 flex-1 text-left`}>
        <span className={`block font-condensed text-[41px] leading-none tabular-nums ${ended ? 'text-accent-text' : ''}`}>{formatTimerDuration(timer.remaining)}</span>
        <span className="block truncate text-xs text-ink-dim">{`${ended ? 'Rest is over' : timer.paused ? 'Paused' : 'Rest'}${next == null ? '' : ` · next ${next}`}`}</span>
      </button>
      {!ended && <button type="button" onClick={() => { unlockRestSound(); timer.adjust(-30) }} className={`${TOUCH_MIN_CLASS} shrink-0 rounded-control border border-line-strong px-2 text-sm`}>−30</button>}
      <button type="button" onClick={() => { unlockRestSound(); timer.adjust(30) }} className={`${TOUCH_MIN_CLASS} shrink-0 rounded-control border border-line-strong px-2 text-sm`}>+30</button>
      {ended
        ? <button type="button" onClick={() => { unlockRestSound(); timer.stop() }} className={`${TOUCH_MIN_CLASS} shrink-0 rounded-control border border-line-strong px-2 text-sm`}>Done</button>
        : <button type="button" onClick={() => { unlockRestSound(); timer.stop() }} className={`${TOUCH_MIN_CLASS} shrink-0 px-2 text-sm text-ink-dim`}>Skip</button>}
    </div>
  </div>
}
