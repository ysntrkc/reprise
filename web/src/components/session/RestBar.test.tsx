import { fireEvent, render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import type { RestTimer } from '../../features/session/hooks/useRestTimer'
import { unlockRestSound } from '../../features/session/restSound'
import RestBar from './RestBar'
import RestScreen from './RestScreen'

vi.mock('../../features/session/restSound', () => ({ unlockRestSound: vi.fn(), scheduleRestSound: vi.fn(() => vi.fn()) }))

const timer = (patch: Partial<RestTimer> = {}): RestTimer => ({ active: true, remaining: 65, total: 90, running: true, paused: false,
  start: vi.fn(), stop: vi.fn(), adjust: vi.fn(), pause: vi.fn(), resume: vi.fn(), ...patch })
describe('rest controls', () => {
  it('should_adjustSkipAndOpen_when_barButtonsPressed', () => {
    const rest = timer()
    const onOpen = vi.fn()
    render(<RestBar timer={rest} next="Row · set 2" onOpen={onOpen} />)
    expect(screen.getByText('1:05')).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: /1:05/ }))
    fireEvent.click(screen.getByRole('button', { name: '−30' }))
    fireEvent.click(screen.getByRole('button', { name: '+30' }))
    fireEvent.click(screen.getByRole('button', { name: 'Skip' }))
    expect(onOpen).toHaveBeenCalledOnce()
    expect(rest.adjust).toHaveBeenNthCalledWith(1, -30)
    expect(rest.adjust).toHaveBeenNthCalledWith(2, 30)
    expect(rest.stop).toHaveBeenCalledOnce()
  })
  it.each([['−30', 'adjust'], ['+30', 'adjust'], ['Skip', 'stop']] as const)(
    'should_unlockRestSoundBeforeActing_when_barButton%sIsPressed', (name, action) => {
      // Given the bar
      const rest = timer()
      vi.mocked(unlockRestSound).mockClear()
      render(<RestBar timer={rest} next="Row" onOpen={vi.fn()} />)

      // When a control is pressed
      fireEvent.click(screen.getByRole('button', { name }))

      // Then audio was unlocked inside the same tap, ahead of the timer change
      expect(unlockRestSound).toHaveBeenCalledOnce()
      expect(vi.mocked(unlockRestSound).mock.invocationCallOrder[0]).toBeLessThan(vi.mocked(rest[action]).mock.invocationCallOrder[0]!)
    })
  it('should_unlockRestSound_when_theRestClockIsOpened', () => {
    // Given a rest restored after a reload, where no tap has unlocked audio yet
    vi.mocked(unlockRestSound).mockClear()
    render(<RestBar timer={timer()} next="Row" onOpen={vi.fn()} />)

    // When / Then opening the full-screen rest counts as a gesture
    fireEvent.click(screen.getByRole('button', { name: /1:05/ }))
    expect(unlockRestSound).toHaveBeenCalledOnce()
  })
  it.each([
    ['−30 s', 'adjust', false], ['+30 s', 'adjust', false], ['Pause', 'pause', false],
    ['Resume', 'resume', true], ['Start set 2', 'stop', false],
  ] as const)('should_unlockRestSoundBeforeActing_when_screenButton%sIsPressed', (name, action, paused) => {
    // Given the full-screen rest view
    const rest = timer({ paused })
    vi.mocked(unlockRestSound).mockClear()
    render(<RestScreen timer={rest} next="Row" setNumber={2} returnFocus={{ current: null }} onClose={vi.fn()} />)

    // When a control is pressed
    fireEvent.click(screen.getByRole('button', { name }))

    // Then audio was unlocked inside the same tap, ahead of the timer change
    expect(unlockRestSound).toHaveBeenCalledOnce()
    expect(vi.mocked(unlockRestSound).mock.invocationCallOrder[0]).toBeLessThan(vi.mocked(rest[action]).mock.invocationCallOrder[0]!)
  })
  it('should_dropTheNextPart_when_nothingIsLeftToDo', () => {
    // Given a rest after the last set, so there is no next set or exercise to name
    const { rerender } = render(<RestBar timer={timer()} next={null} onOpen={vi.fn()} />)

    // When / Then the bar says only that it is resting, or paused, or over
    expect(screen.getByText('Rest')).toBeInTheDocument()
    expect(screen.queryByText(/next/i)).not.toBeInTheDocument()
    rerender(<RestBar timer={timer({ paused: true, running: false })} next={null} onOpen={vi.fn()} />)
    expect(screen.getByText('Paused')).toBeInTheDocument()
    rerender(<RestBar timer={timer({ remaining: 0, running: false })} next={null} onOpen={vi.fn()} />)
    expect(screen.getByText('Rest is over')).toBeInTheDocument()
  })
  it('should_omitTheNextLine_when_theRestScreenHasNothingToName', () => {
    // Given / When
    render(<RestScreen timer={timer()} next={null} setNumber={null} returnFocus={{ current: null }} onClose={vi.fn()} />)

    // Then
    expect(screen.queryByText(/Next:/)).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'End rest' })).toBeInTheDocument()
  })
  it('should_keepZeroAndPausedRestVisible_when_notRunning', () => {
    const { rerender } = render(<RestBar timer={timer({ remaining: 0, running: false })} next="Row" onOpen={vi.fn()} />)
    expect(screen.getByText('Rest is over · next Row')).toBeInTheDocument()
    expect(screen.getByText('0:00')).toHaveClass('text-accent-text')
    rerender(<RestBar timer={timer({ paused: true, running: false })} next="Row" onOpen={vi.fn()} />)
    expect(screen.getByText('Paused · next Row')).toBeInTheDocument()
    rerender(<RestBar timer={timer({ active: false, remaining: 0, total: 0, running: false })} next="Row" onOpen={vi.fn()} />)
    expect(screen.queryByRole('button')).not.toBeInTheDocument()
  })
  it('should_showNextAndOnlyPlusThirtyAndDone_when_barReachesZero', () => {
    // Given a rest bar that has reached 0:00 with a next set waiting
    const rest = timer({ remaining: 0, running: false })
    render(<RestBar timer={rest} next="Row · set 2" onOpen={vi.fn()} />)

    // When / Then only +30 and Done are offered, and Done stops the timer after unlocking audio
    expect(screen.getByText('Rest is over · next Row · set 2')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '+30' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Done' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: '−30' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Skip' })).not.toBeInTheDocument()
    vi.mocked(unlockRestSound).mockClear()
    fireEvent.click(screen.getByRole('button', { name: '+30' }))
    expect(unlockRestSound).toHaveBeenCalledOnce()
    expect(rest.adjust).toHaveBeenCalledExactlyOnceWith(30)
    vi.mocked(unlockRestSound).mockClear()
    fireEvent.click(screen.getByRole('button', { name: 'Done' }))
    expect(unlockRestSound).toHaveBeenCalledOnce()
    expect(vi.mocked(unlockRestSound).mock.invocationCallOrder[0]).toBeLessThan(vi.mocked(rest.stop).mock.invocationCallOrder[0]!)
    expect(rest.stop).toHaveBeenCalledOnce()
  })
  it('should_showNextAndOnlyPlusThirtyAndDone_when_screenReachesZero', () => {
    // Given the full-screen rest view at 0:00
    const rest = timer({ remaining: 0, running: false })
    const onClose = vi.fn()
    const { rerender } = render(<RestScreen timer={rest} next="Row · set 2" setNumber={2} returnFocus={{ current: null }} onClose={onClose} />)

    // When / Then it shows the same 0:00 state as the bar
    expect(screen.getByText('Rest is over · next Row · set 2')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '+30' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Done' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /−30/ })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Skip' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Pause|Resume/ })).not.toBeInTheDocument()
    vi.mocked(unlockRestSound).mockClear()
    fireEvent.click(screen.getByRole('button', { name: '+30' }))
    expect(unlockRestSound).toHaveBeenCalledOnce()
    expect(rest.adjust).toHaveBeenCalledExactlyOnceWith(30)
    vi.mocked(unlockRestSound).mockClear()
    fireEvent.click(screen.getByRole('button', { name: 'Done' }))
    expect(unlockRestSound).toHaveBeenCalledOnce()
    expect(vi.mocked(unlockRestSound).mock.invocationCallOrder[0]).toBeLessThan(vi.mocked(rest.stop).mock.invocationCallOrder[0]!)
    expect(rest.stop).toHaveBeenCalledOnce()
    expect(onClose).toHaveBeenCalledOnce()
    rerender(<RestScreen timer={rest} next={null} setNumber={null} returnFocus={{ current: null }} onClose={onClose} />)
    expect(screen.getByText('Rest is over')).toBeInTheDocument()
    expect(screen.queryByText(/next/i)).not.toBeInTheDocument()
  })
  it('should_trapRestoreFocusAndControlRest_when_dialogOpened', () => {
    const rest = timer()
    const onClose = vi.fn()
    const trigger = document.createElement('button')
    document.body.append(trigger)
    trigger.focus()
    const { unmount, rerender } = render(<RestScreen timer={rest} next="Row · set 2 · 60 kg × 8" setNumber={2} returnFocus={{ current: trigger }} onClose={onClose} />)
    const hide = screen.getByRole('button', { name: 'Hide' })
    hide.focus()
    fireEvent.keyDown(hide, { key: 'Tab' })
    expect(screen.getByRole('button', { name: '−30 s' })).toHaveFocus()
    fireEvent.keyDown(document.activeElement!, { key: 'Tab', shiftKey: true })
    expect(hide).toHaveFocus()
    fireEvent.click(screen.getByRole('button', { name: '−30 s' }))
    fireEvent.click(screen.getByRole('button', { name: '+30 s' }))
    expect(rest.adjust).toHaveBeenNthCalledWith(1, -30)
    expect(rest.adjust).toHaveBeenNthCalledWith(2, 30)
    fireEvent.click(screen.getByRole('button', { name: 'Pause' }))
    expect(rest.pause).toHaveBeenCalledOnce()
    rerender(<RestScreen timer={{ ...rest, paused: true }} next="Row" setNumber={2} returnFocus={{ current: trigger }} onClose={onClose} />)
    fireEvent.click(screen.getByRole('button', { name: 'Resume' }))
    expect(rest.resume).toHaveBeenCalledOnce()
    fireEvent.click(screen.getByRole('button', { name: 'Start set 2' }))
    expect(rest.stop).toHaveBeenCalledOnce()
    fireEvent.keyDown(screen.getByRole('dialog'), { key: 'Escape' })
    expect(onClose).toHaveBeenCalledTimes(2)
    unmount()
    expect(trigger).toHaveFocus()
    trigger.remove()
  })
})
