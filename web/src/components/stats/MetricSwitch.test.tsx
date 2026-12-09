import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import MetricSwitch from './MetricSwitch'

describe('MetricSwitch', () => {
  it('should_renderNothing_when_fewerThanTwoMetricsAreOffered', () => {
    // given / when: a switch with one position is not a choice
    const { container } = render(
      <MetricSwitch offered={['DURATION']} metric="DURATION" onChange={vi.fn()} />,
    )

    // then
    expect(container).toBeEmptyDOMElement()
  })

  it('should_offerEveryProvenMetricAndMarkTheCurrent_when_rendered', () => {
    // given / when
    render(
      <MetricSwitch
        offered={['EST_ONE_REP_MAX', 'TOP_SET_WEIGHT', 'TOTAL_VOLUME']}
        metric="TOP_SET_WEIGHT"
        onChange={vi.fn()}
      />,
    )

    // then
    expect(screen.getByRole('button', { name: 'Top set' })).toHaveAttribute('aria-pressed', 'true')
    expect(screen.getByRole('button', { name: 'e1RM' })).toHaveAttribute('aria-pressed', 'false')
    expect(screen.getByRole('button', { name: 'Volume' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Time' })).not.toBeInTheDocument()
  })

  it('should_reportTheChoice_when_aMetricIsPressed', async () => {
    // given
    const onChange = vi.fn()
    render(
      <MetricSwitch
        offered={['EST_ONE_REP_MAX', 'TOTAL_VOLUME']}
        metric="EST_ONE_REP_MAX"
        onChange={onChange}
      />,
    )

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Volume' }))

    // then
    expect(onChange).toHaveBeenCalledWith('TOTAL_VOLUME')
  })
})
