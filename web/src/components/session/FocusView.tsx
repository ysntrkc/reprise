import { useRef, type ReactNode } from 'react'
import { TOUCH_MIN_CLASS } from '../ui/touch'
import SessionClock, { type SessionClockSource } from './SessionClock'

// Safari's system back/forward gesture starts at the screen edge; a swipe there must not also change exercise (spec R6).
export const EDGE_GUARD_PX = 24

type Props = {
  position: number
  names: string[]
  done: boolean[]
  blocked: boolean
  onMove: (delta: number) => void
  onList: () => void
  clock?: SessionClockSource
  children: ReactNode
}

export default function FocusView({ position, names, done, blocked, onMove, onList, clock, children }: Props) {
  const region = useRef<HTMLDivElement>(null)
  const start = useRef<{ x: number; y: number; top: boolean; edge: boolean } | null>(null)
  const begin = (x: number, y: number, target: EventTarget, body: HTMLElement, edge: boolean) => {
    start.current = !blocked && target instanceof Element && region.current?.contains(target) && !target.closest('input, textarea, select, [role="dialog"]')
      ? { x, y, top: body.scrollTop === 0 && window.scrollY === 0, edge } : null
  }
  const end = (x: number, y: number, target: EventTarget) => {
    if (!(target instanceof Node) || !region.current?.contains(target)) { start.current = null; return }
    const origin = start.current
    start.current = null
    if (blocked || origin == null) return
    const dx = x - origin.x
    const dy = y - origin.y
    if (!origin.edge && Math.abs(dx) > 50 && Math.abs(dx) > Math.abs(dy) * 1.5) {
      if (dx < 0 && position < names.length) onMove(1)
      if (dx > 0 && position > 1) onMove(-1)
    } else if (dy > 70 && origin.top && Math.abs(dy) > Math.abs(dx) * 1.5) onList()
  }
  return <>
    <header className="flex items-center gap-0.5 px-4">
      <button type="button" onClick={onList} className={`${TOUCH_MIN_CLASS} px-2 font-condensed text-ink-dim`}>{position} of {names.length}</button>
      {clock != null && <SessionClock status={clock.status} startedAt={clock.startedAt} />}
      {/* min-w-0 instead of the touch floor's min-w-touch: the button must shrink so a long name truncates. */}
      <button type="button" disabled={position >= names.length} onClick={() => onMove(1)}
        className="flex min-h-touch min-w-0 flex-1 items-center justify-end px-2 text-sm text-ink-dim">
        <span className="truncate">{position < names.length ? `Next: ${names[position]}` : 'Last exercise'}</span>
      </button>
    </header>
    <div aria-hidden="true" className="flex gap-1 px-5 pb-2">
      {names.map((_name, index) => <span key={index} className={`h-0.5 flex-1 ${index === position - 1 ? 'bg-accent' : done[index] ? 'bg-ink-mute' : 'bg-line'}`} />)}
    </div>
    <div ref={region} role="region" aria-label="Focus exercise" className="min-h-0 flex-1 touch-pan-y"
      onTouchStart={(event) => {
        const touch = event.touches[0]
        if (touch) begin(touch.clientX, touch.clientY, event.target, event.currentTarget, touch.clientX < EDGE_GUARD_PX || touch.clientX > window.innerWidth - EDGE_GUARD_PX)
      }}
      onTouchEnd={(event) => { const touch = event.changedTouches[0]; if (touch) end(touch.clientX, touch.clientY, event.target) }}
      onTouchCancel={() => { start.current = null }}
      onPointerDown={(event) => { if (event.pointerType === 'mouse' && event.button === 0) begin(event.clientX, event.clientY, event.target, event.currentTarget, false) }}
      onPointerUp={(event) => { if (event.pointerType === 'mouse') end(event.clientX, event.clientY, event.target) }}
      onPointerCancel={() => { start.current = null }}>
      {children}
    </div>
    {position > 1 && <button type="button" onClick={() => onMove(-1)} className={`${TOUCH_MIN_CLASS} text-sm text-ink-dim`}>Previous exercise</button>}
  </>
}
