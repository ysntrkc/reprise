import { useRef, type RefObject } from 'react'
import { useModalDialog } from '../ui/useModalDialog'
import { createPortal } from 'react-dom'
import type { RestTimer } from '../../features/session/hooks/useRestTimer'
import { formatTimerDuration } from '../../features/stats/format'
import { unlockRestSound } from '../../features/session/restSound'
import { TOUCH_MIN_CLASS } from '../ui/touch'
import { RestProgress } from './RestBar'

type Props = { timer: RestTimer; next: string | null; setNumber: number | null; returnFocus: RefObject<HTMLButtonElement | null>; onClose: () => void }

export default function RestScreen({ timer, next, setNumber, returnFocus, onClose }: Props) {
  const dialog = useRef<HTMLDivElement>(null)
  const onKeyDown = useModalDialog(dialog, { onClose, returnFocus })
  // Audio can only be unlocked inside the tap itself, so every rest control does it before acting.
  const tap = (run: () => void) => () => { unlockRestSound(); run() }
  const ended = timer.remaining === 0
  return createPortal(<div ref={dialog} role="dialog" aria-modal="true" aria-label="Rest"
    className="fixed inset-0 z-50 flex flex-col bg-ground text-ink"
    onKeyDown={onKeyDown}>
    <div className="flex flex-1 flex-col items-center justify-center gap-3 px-5 text-center">
      <h2 className="text-xs uppercase tracking-widest text-ink-dim">{timer.paused ? 'Paused' : 'Rest'}</h2>
      <p className={`font-condensed text-[120px] leading-none tabular-nums ${ended ? 'text-accent-text' : timer.paused ? 'text-ink-dim' : ''}`}>{formatTimerDuration(timer.remaining)}</p>
      <p className="text-sm text-ink-dim">of {formatTimerDuration(timer.total)}</p>
      <RestProgress timer={timer} />
      {ended
        ? <p className="text-sm">{`Rest is over${next == null ? '' : ` · next ${next}`}`}</p>
        : next != null && <p className="text-sm">Next: {next}</p>}
      <div className="mt-4 flex w-full gap-2">
        {ended ? (
          <button type="button" onClick={tap(() => timer.adjust(30))} className={`${TOUCH_MIN_CLASS} flex-1 border border-line-strong`}>+30</button>
        ) : (
          <>
            <button type="button" onClick={tap(() => timer.adjust(-30))} className={`${TOUCH_MIN_CLASS} flex-1 border border-line-strong`}>−30 s</button>
            <button type="button" onClick={tap(timer.paused ? timer.resume : timer.pause)} className={`${TOUCH_MIN_CLASS} flex-1 border border-line-strong`}>{timer.paused ? 'Resume' : 'Pause'}</button>
            <button type="button" onClick={tap(() => timer.adjust(30))} className={`${TOUCH_MIN_CLASS} flex-1 border border-line-strong`}>+30 s</button>
          </>
        )}
      </div>
    </div>
    <footer className="grid gap-2 border-t border-line bg-surface px-5 pt-3 pb-[max(12px,env(safe-area-inset-bottom))]">
      <button type="button" onClick={tap(() => { timer.stop(); onClose() })} className="min-h-14 w-full bg-accent px-4 font-semibold text-accent-ink">{ended ? 'Done' : setNumber == null ? 'End rest' : `Start set ${setNumber}`}</button>
      <button type="button" onClick={onClose} className={`${TOUCH_MIN_CLASS} text-ink-dim`}>Hide</button>
    </footer>
  </div>, document.body)
}
