import { act, fireEvent, render, screen } from '@testing-library/react'
import { createPortal } from 'react-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import FocusView from './FocusView'

describe('FocusView navigation', () => {
  it('should_ignorePortalBackdropTouchesAndMouse_when_eventsBubbleThroughReact', () => {
    class MousePointerEvent extends MouseEvent {
      pointerType: string
      constructor(type: string, init: PointerEventInit) { super(type, init); this.pointerType = init.pointerType ?? 'mouse' }
    }
    vi.stubGlobal('PointerEvent', MousePointerEvent)
    const onMove = vi.fn()
    const onList = vi.fn()
    render(<FocusView position={1} names={['Bench', 'Row']} done={[]} onMove={onMove} onList={onList} blocked={false}>
      {createPortal(<div data-testid="sheet-backdrop">Backdrop</div>, document.body)}
    </FocusView>)
    const backdrop = screen.getByTestId('sheet-backdrop')
    fireEvent.touchStart(backdrop, { touches: [{ clientX: 100, clientY: 10 }] })
    fireEvent.touchEnd(backdrop, { changedTouches: [{ clientX: 0, clientY: 10 }] })
    fireEvent.pointerDown(backdrop, { clientX: 100, clientY: 10, pointerType: 'mouse', button: 0 })
    fireEvent.pointerUp(backdrop, { clientX: 0, clientY: 10, pointerType: 'mouse' })
    expect(onMove).not.toHaveBeenCalled()
    expect(onList).not.toHaveBeenCalled()
    vi.unstubAllGlobals()
  })
  it('should_navigateAndOpenList_when_swipedOrButtonsPressed', () => {
    const onMove = vi.fn()
    const onList = vi.fn()
    render(<FocusView position={1} names={['Bench', 'Row']} done={[false, false]} onMove={onMove} onList={onList} blocked={false}><input aria-label="Reps" /></FocusView>)
    const body = screen.getByRole('region', { name: 'Focus exercise' })
    fireEvent.touchStart(body, { touches: [{ clientX: 100, clientY: 10 }] })
    fireEvent.touchEnd(body, { changedTouches: [{ clientX: 20, clientY: 12 }] })
    expect(onMove).toHaveBeenCalledWith(1)
    fireEvent.touchStart(body, { touches: [{ clientX: 10, clientY: 10 }] })
    fireEvent.touchEnd(body, { changedTouches: [{ clientX: 10, clientY: 90 }] })
    expect(onList).toHaveBeenCalledTimes(1)
    fireEvent.click(screen.getByRole('button', { name: 'Next: Row' }))
    fireEvent.click(screen.getByRole('button', { name: '1 of 2' }))
    expect(onMove).toHaveBeenCalledTimes(2)
    expect(onList).toHaveBeenCalledTimes(2)
  })
  it('should_openListOnlyAtDocumentTop_when_swipingDown', () => {
    const onList = vi.fn()
    render(<FocusView position={1} names={['Bench']} done={[]} onMove={vi.fn()} onList={onList} blocked={false}><p>Body</p></FocusView>)
    const body = screen.getByRole('region', { name: 'Focus exercise' })
    vi.spyOn(window, 'scrollY', 'get').mockReturnValue(50)
    fireEvent.touchStart(body, { touches: [{ clientX: 10, clientY: 10 }] })
    fireEvent.touchEnd(body, { changedTouches: [{ clientX: 10, clientY: 100 }] })
    expect(onList).not.toHaveBeenCalled()
    vi.spyOn(window, 'scrollY', 'get').mockReturnValue(0)
    fireEvent.touchStart(body, { touches: [{ clientX: 10, clientY: 10 }] })
    fireEvent.touchEnd(body, { changedTouches: [{ clientX: 10, clientY: 100 }] })
    expect(onList).toHaveBeenCalledOnce()
    vi.restoreAllMocks()
  })
  it('should_moveBackAndIgnoreVerticalScrollAndSmallSwipes_when_touchingBody', () => {
    const onMove = vi.fn()
    const onList = vi.fn()
    render(<FocusView position={2} names={['Bench', 'Row']} done={[true, false]} onMove={onMove} onList={onList} blocked={false}><p>Body</p></FocusView>)
    const body = screen.getByRole('region', { name: 'Focus exercise' })
    fireEvent.touchStart(body, { touches: [{ clientX: 50, clientY: 10 }] })
    fireEvent.touchEnd(body, { changedTouches: [{ clientX: 120, clientY: 15 }] })
    expect(onMove).toHaveBeenCalledWith(-1)
    fireEvent.click(screen.getByRole('button', { name: 'Previous exercise' }))
    expect(onMove).toHaveBeenCalledTimes(2)
    expect(screen.getByRole('button', { name: 'Last exercise' })).toBeDisabled()
    body.scrollTop = 20
    fireEvent.touchStart(body, { touches: [{ clientX: 10, clientY: 10 }] })
    fireEvent.touchEnd(body, { changedTouches: [{ clientX: 12, clientY: 100 }] })
    expect(onList).not.toHaveBeenCalled()
    fireEvent.touchStart(body, { touches: [{ clientX: 100, clientY: 10 }] })
    fireEvent.touchEnd(body, { changedTouches: [{ clientX: 20, clientY: 70 }] })
    fireEvent.touchStart(body, { touches: [{ clientX: 100, clientY: 10 }] })
    fireEvent.touchEnd(body, { changedTouches: [{ clientX: 70, clientY: 10 }] })
    expect(onMove).toHaveBeenCalledTimes(2)
  })

  it('should_navigateWithMouseWithoutCapturingBody_when_draggedHorizontally', () => {
    class MousePointerEvent extends MouseEvent {
      pointerType: string
      constructor(type: string, init: PointerEventInit) { super(type, init); this.pointerType = init.pointerType ?? 'mouse' }
    }
    vi.stubGlobal('PointerEvent', MousePointerEvent)
    const onMove = vi.fn()
    render(<FocusView position={1} names={['Bench', 'Row']} done={[]} onMove={onMove} onList={vi.fn()} blocked={false}><p>Body</p></FocusView>)
    const body = screen.getByRole('region', { name: 'Focus exercise' })
    const capture = vi.fn()
    body.setPointerCapture = capture
    fireEvent.pointerDown(body, { clientX: 100, clientY: 10, pointerType: 'mouse', button: 0 })
    fireEvent.pointerUp(body, { clientX: 10, clientY: 10, pointerType: 'mouse' })
    expect(onMove).toHaveBeenCalledWith(1)
    expect(capture).not.toHaveBeenCalled()
    vi.unstubAllGlobals()
  })

  it('should_ignoreSwipes_when_blockedOrStartingOnInput', () => {
    const onMove = vi.fn()
    const onList = vi.fn()
    const { rerender } = render(<FocusView position={1} names={['Bench', 'Row']} done={[]} onMove={onMove} onList={onList} blocked={false}><input aria-label="Reps" /></FocusView>)
    const input = screen.getByLabelText('Reps')
    fireEvent.touchStart(input, { touches: [{ clientX: 100, clientY: 10 }] })
    fireEvent.touchEnd(input, { changedTouches: [{ clientX: 0, clientY: 10 }] })
    rerender(<FocusView position={1} names={['Bench', 'Row']} done={[]} onMove={onMove} onList={onList} blocked><p>Body</p></FocusView>)
    const body = screen.getByRole('region', { name: 'Focus exercise' })
    fireEvent.touchStart(body, { touches: [{ clientX: 100, clientY: 10 }] })
    fireEvent.touchEnd(body, { changedTouches: [{ clientX: 0, clientY: 10 }] })
    expect(onMove).not.toHaveBeenCalled()
    expect(onList).not.toHaveBeenCalled()
  })

  it('should_ignoreASwipe_when_theTouchStartsWithin24pxOfTheLeftEdge', () => {
    vi.spyOn(window, 'innerWidth', 'get').mockReturnValue(393)
    const onMove = vi.fn()
    render(<FocusView position={2} names={['Bench', 'Row']} done={[]} onMove={onMove} onList={vi.fn()} blocked={false}><p>Body</p></FocusView>)
    const body = screen.getByRole('region', { name: 'Focus exercise' })
    fireEvent.touchStart(body, { touches: [{ clientX: 10, clientY: 10 }] })
    fireEvent.touchEnd(body, { changedTouches: [{ clientX: 200, clientY: 10 }] })
    expect(onMove).not.toHaveBeenCalled()
    vi.restoreAllMocks()
  })

  it('should_ignoreASwipe_when_theTouchStartsWithin24pxOfTheRightEdge', () => {
    vi.spyOn(window, 'innerWidth', 'get').mockReturnValue(393)
    const onMove = vi.fn()
    render(<FocusView position={1} names={['Bench', 'Row']} done={[]} onMove={onMove} onList={vi.fn()} blocked={false}><p>Body</p></FocusView>)
    const body = screen.getByRole('region', { name: 'Focus exercise' })
    fireEvent.touchStart(body, { touches: [{ clientX: 385, clientY: 10 }] })
    fireEvent.touchEnd(body, { changedTouches: [{ clientX: 150, clientY: 10 }] })
    expect(onMove).not.toHaveBeenCalled()
    vi.restoreAllMocks()
  })

  it('should_moveToThePreviousExercise_when_aTouchSwipeStartsAt24px', () => {
    vi.spyOn(window, 'innerWidth', 'get').mockReturnValue(393)
    const onMove = vi.fn()
    render(<FocusView position={2} names={['Bench', 'Row']} done={[]} onMove={onMove} onList={vi.fn()} blocked={false}><p>Body</p></FocusView>)
    const body = screen.getByRole('region', { name: 'Focus exercise' })
    fireEvent.touchStart(body, { touches: [{ clientX: 24, clientY: 10 }] })
    fireEvent.touchEnd(body, { changedTouches: [{ clientX: 200, clientY: 10 }] })
    expect(onMove).toHaveBeenCalledWith(-1)
    vi.restoreAllMocks()
  })

  it('should_openTheList_when_aPullDownStartsInTheEdgeZone', () => {
    vi.spyOn(window, 'innerWidth', 'get').mockReturnValue(393)
    vi.spyOn(window, 'scrollY', 'get').mockReturnValue(0)
    const onList = vi.fn()
    render(<FocusView position={1} names={['Bench']} done={[]} onMove={vi.fn()} onList={onList} blocked={false}><p>Body</p></FocusView>)
    const body = screen.getByRole('region', { name: 'Focus exercise' })
    fireEvent.touchStart(body, { touches: [{ clientX: 10, clientY: 10 }] })
    fireEvent.touchEnd(body, { changedTouches: [{ clientX: 10, clientY: 100 }] })
    expect(onList).toHaveBeenCalledOnce()
    vi.restoreAllMocks()
  })

  it('should_keepTheMouseSwipe_when_thePointerStartsAtTheEdge', () => {
    class MousePointerEvent extends MouseEvent {
      pointerType: string
      constructor(type: string, init: PointerEventInit) { super(type, init); this.pointerType = init.pointerType ?? 'mouse' }
    }
    vi.stubGlobal('PointerEvent', MousePointerEvent)
    vi.spyOn(window, 'innerWidth', 'get').mockReturnValue(393)
    const onMove = vi.fn()
    render(<FocusView position={2} names={['Bench', 'Row']} done={[]} onMove={onMove} onList={vi.fn()} blocked={false}><p>Body</p></FocusView>)
    const body = screen.getByRole('region', { name: 'Focus exercise' })
    fireEvent.pointerDown(body, { clientX: 5, clientY: 10, pointerType: 'mouse', button: 0 })
    fireEvent.pointerUp(body, { clientX: 200, clientY: 10, pointerType: 'mouse' })
    expect(onMove).toHaveBeenCalledWith(-1)
    vi.unstubAllGlobals()
    vi.restoreAllMocks()
  })

  describe('workout clock', () => {
    afterEach(() => { vi.useRealTimers() })
    const view = (clock?: { status: 'DRAFT' | 'COMPLETED'; startedAt: string | null }) =>
      <FocusView position={1} names={['Bench', 'Row']} done={[]} onMove={vi.fn()} onList={vi.fn()} blocked={false} clock={clock}><p>Body</p></FocusView>

    it('should_showTheElapsedTimeAndKeepTicking_when_aDraftSessionStarted4215Ago', () => {
      // given: a draft session started 42:15 ago
      vi.useFakeTimers({ toFake: ['Date', 'setInterval', 'clearInterval'] })
      render(view({ status: 'DRAFT', startedAt: new Date(Date.now() - (42 * 60 + 15) * 1000).toISOString() }))

      // then
      const clock = screen.getByRole('timer', { name: 'Session time: 42 minutes' })
      expect(clock).toHaveTextContent('42:15')

      // when
      act(() => { vi.advanceTimersByTime(3000) })

      // then
      expect(clock).toHaveTextContent('42:18')
    })

    it('should_showZero_when_startedAtIsInTheFuture', () => {
      // given: a start stamp ahead of this device's corrected clock
      render(view({ status: 'DRAFT', startedAt: new Date(Date.now() + 60_000).toISOString() }))

      // then
      expect(screen.getByRole('timer')).toHaveTextContent('0:00')
    })

    it('should_placeTheClockBesideThePositionAndTruncateALongNextName_when_theHeaderIsNarrow', () => {
      // given
      const longName = 'Incline dumbbell bench press with a very long descriptive name'
      render(<FocusView position={1} names={['Bench', longName]} done={[]} onMove={vi.fn()} onList={vi.fn()} blocked={false}
        clock={{ status: 'DRAFT', startedAt: new Date(Date.now() - 60_000).toISOString() }}><p>Body</p></FocusView>)

      // then: position, then clock, then next; the next name sits in a truncating element and keeps its accessible name
      const position = screen.getByRole('button', { name: '1 of 2' })
      const clock = screen.getByRole('timer')
      const next = screen.getByRole('button', { name: `Next: ${longName}` })
      expect(position.compareDocumentPosition(clock) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
      expect(clock.compareDocumentPosition(next) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
      expect(screen.getByText(`Next: ${longName}`)).toHaveClass('truncate')
    })

    it.each([
      ['startedAt is null', { status: 'DRAFT' as const, startedAt: null }],
      ['the session is completed', { status: 'COMPLETED' as const, startedAt: '2026-08-27T10:00:00Z' }],
      ['no clock is given', undefined],
    ])('should_hideTheClock_when_%s', (_name, clock) => {
      // given / when
      render(view(clock))

      // then
      expect(screen.queryByRole('timer')).not.toBeInTheDocument()
    })
  })
})
