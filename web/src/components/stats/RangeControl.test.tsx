import { fireEvent, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import { TOUCH_MIN_CLASS } from '../ui/touch'
import type { StatsRange } from '../../features/stats/range'
import RangeControl from './RangeControl'

const ALL: StatsRange = { kind: 'preset', preset: 'all' }

/** jsdom's `type="date"` input does not accept typed characters; `change` is how it is driven. */
const setDate = (label: string, value: string) =>
  fireEvent.change(screen.getByLabelText(label), { target: { value } })

describe('RangeControl', () => {
  it('should_markTheCurrentPreset_when_rendered', () => {
    // given / when
    render(<RangeControl range={{ kind: 'preset', preset: '3m' }} onChange={vi.fn()} />)

    // then
    expect(screen.getByRole('button', { name: '3M' })).toHaveAttribute('aria-pressed', 'true')
    expect(screen.getByRole('button', { name: 'All' })).toHaveAttribute('aria-pressed', 'false')
  })

  it('should_reportThePreset_when_oneIsChosen', async () => {
    // given
    const onChange = vi.fn()
    render(<RangeControl range={ALL} onChange={onChange} />)

    // when
    await userEvent.click(screen.getByRole('button', { name: '1Y' }))

    // then
    expect(onChange).toHaveBeenCalledWith({ kind: 'preset', preset: '1y' })
  })

  it('should_revealTheDateInputsAndChangeNothingYet_when_customIsChosen', async () => {
    // given
    const onChange = vi.fn()
    render(<RangeControl range={ALL} onChange={onChange} />)

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Custom' }))

    // then: an empty pair is not a range, so nothing is requested until Apply
    expect(screen.getByLabelText('From')).toBeInTheDocument()
    expect(screen.getByLabelText('To')).toBeInTheDocument()
    expect(onChange).not.toHaveBeenCalled()
  })

  it('should_refuseAndSayWhy_when_onlyOneDateIsGiven', async () => {
    // given
    render(<RangeControl range={ALL} onChange={vi.fn()} />)
    await userEvent.click(screen.getByRole('button', { name: 'Custom' }))

    // when
    setDate('From', '2026-01-01')

    // then
    expect(screen.getByRole('alert')).toHaveTextContent('Choose both dates.')
    expect(screen.getByRole('button', { name: 'Apply' })).toBeDisabled()
  })

  it('should_refuseAndSayWhy_when_theRangeIsInverted', async () => {
    // given
    render(<RangeControl range={ALL} onChange={vi.fn()} />)
    await userEvent.click(screen.getByRole('button', { name: 'Custom' }))

    // when
    setDate('From', '2026-03-01')
    setDate('To', '2026-01-01')

    // then: the server's own 400 stays reachable, but the user is not made to earn it
    expect(screen.getByRole('alert')).toHaveTextContent(
      'The start date must be on or before the end date.',
    )
    expect(screen.getByRole('button', { name: 'Apply' })).toBeDisabled()
  })

  it('should_reportTheRange_when_aValidPairIsApplied', async () => {
    // given
    const onChange = vi.fn()
    render(<RangeControl range={ALL} onChange={onChange} />)
    await userEvent.click(screen.getByRole('button', { name: 'Custom' }))
    setDate('From', '2026-01-01')
    setDate('To', '2026-03-01')

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Apply' }))

    // then
    expect(onChange).toHaveBeenCalledWith({ kind: 'custom', from: '2026-01-01', to: '2026-03-01' })
  })

  it('should_openOnTheAppliedDates_when_theRangeArrivesAsCustom', () => {
    // given / when: a reload or a back navigation onto ?range=custom&from=…&to=…
    render(
      <RangeControl range={{ kind: 'custom', from: '2026-01-01', to: '2026-03-01' }} onChange={vi.fn()} />,
    )

    // then
    expect(screen.getByLabelText('From')).toHaveValue('2026-01-01')
    expect(screen.getByRole('button', { name: 'Custom' })).toHaveAttribute('aria-pressed', 'true')
  })

  it('should_followTheUrl_when_theRangeChangesBackToAPreset', async () => {
    // given: the custom panel is open
    const { rerender } = render(<RangeControl range={ALL} onChange={vi.fn()} />)
    await userEvent.click(screen.getByRole('button', { name: 'Custom' }))
    expect(screen.getByLabelText('From')).toBeInTheDocument()

    // when: the browser's back button lands on a preset range
    rerender(<RangeControl range={{ kind: 'preset', preset: '3m' }} onChange={vi.fn()} />)

    // then: the control is not left showing a custom panel the URL no longer describes
    expect(screen.queryByLabelText('From')).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: '3M' })).toHaveAttribute('aria-pressed', 'true')
  })

  it('should_keepTheTypedDates_when_customIsAbandonedAndReopened', async () => {
    // given: a pair is typed but a preset is tapped instead of Apply
    const onChange = vi.fn()
    const { rerender } = render(<RangeControl range={ALL} onChange={onChange} />)
    await userEvent.click(screen.getByRole('button', { name: 'Custom' }))
    setDate('From', '2026-01-01')
    setDate('To', '2026-03-01')
    await userEvent.click(screen.getByRole('button', { name: '3M' }))
    rerender(<RangeControl range={{ kind: 'preset', preset: '3m' }} onChange={onChange} />)
    expect(screen.queryByLabelText('From')).not.toBeInTheDocument()

    // when: the user reopens Custom
    await userEvent.click(screen.getByRole('button', { name: 'Custom' }))

    // then: the dates are still there — a mis-tapped preset does not mean retyping them, and
    // nothing was applied by the reopen itself
    expect(screen.getByLabelText('From')).toHaveValue('2026-01-01')
    expect(screen.getByLabelText('To')).toHaveValue('2026-03-01')
    expect(onChange).toHaveBeenCalledTimes(1)
    expect(onChange).toHaveBeenCalledWith({ kind: 'preset', preset: '3m' })
  })

  it('should_meetTheTouchFloor_when_rendered', async () => {
    // given / when
    render(<RangeControl range={ALL} onChange={vi.fn()} />)
    await userEvent.click(screen.getByRole('button', { name: 'Custom' }))

    // then: every control, the date inputs included — this is a screen used in a gym
    for (const button of screen.getAllByRole('button')) expect(button).toHaveClass(TOUCH_MIN_CLASS)
    expect(screen.getByLabelText('From')).toHaveClass(TOUCH_MIN_CLASS)
  })
})
