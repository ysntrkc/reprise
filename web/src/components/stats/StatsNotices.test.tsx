import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import { StaleNotice, StatsFallback, UnsyncedNotice } from './StatsNotices'

// 2026-09-11T14:32 in the device's own timezone, because that is what the stamp reads in.
const AT_1432 = new Date(2026, 8, 11, 14, 32).getTime()

describe('UnsyncedNotice', () => {
  it('should_renderNothing_when_theQueueIsEmpty', () => {
    // given / when
    const { container } = render(<UnsyncedNotice count={0} />)

    // then
    expect(container).toBeEmptyDOMElement()
  })

  it('should_sayHowManySessionsAreNotCounted_when_theQueueHoldsSome', () => {
    // given / when: the accepted consequence of S1, said out loud rather than left silent
    render(<UnsyncedNotice count={2} />)

    // then
    expect(
      screen.getByText("2 sessions on this device aren't synced yet and aren't counted."),
    ).toBeInTheDocument()
  })
})

describe('StaleNotice', () => {
  it('should_stampTheDataOffline_when_theRefreshIsPaused', () => {
    // given / when
    render(<StaleNotice since={AT_1432} failed={false} onRetry={vi.fn()} />)

    // then: no retry — the query is paused, and resumes itself when the network returns
    expect(screen.getByText('Offline · as of 14:32')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Retry' })).not.toBeInTheDocument()
  })

  it('should_offerARetry_when_theRefreshFailed', async () => {
    // given
    const onRetry = vi.fn()
    render(<StaleNotice since={AT_1432} failed onRetry={onRetry} />)

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Retry' }))

    // then
    expect(screen.getByText("Couldn't refresh · as of 14:32")).toBeInTheDocument()
    expect(onRetry).toHaveBeenCalledTimes(1)
  })
})

describe('StatsFallback', () => {
  it('should_showASkeleton_when_theFirstFetchIsRunning', () => {
    // given / when
    render(<StatsFallback state={{ kind: 'loading' }} onRetry={vi.fn()} />)

    // then
    expect(screen.getByRole('status')).toHaveAccessibleName('Loading')
  })

  it('should_sayStatsNeedAConnection_when_nothingWasEverLoaded', () => {
    // given / when
    render(<StatsFallback state={{ kind: 'needs-connection' }} onRetry={vi.fn()} />)

    // then: no retry control, for the same reason as above
    expect(screen.getByText('Stats need a connection.')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Retry' })).not.toBeInTheDocument()
  })

  it('should_offerARetry_when_theFetchFailed', async () => {
    // given
    const onRetry = vi.fn()
    render(<StatsFallback state={{ kind: 'failed', message: "Couldn't reach Reprise." }} onRetry={onRetry} />)

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Retry' }))

    // then
    expect(screen.getByText("Couldn't reach Reprise.")).toBeInTheDocument()
    expect(onRetry).toHaveBeenCalledTimes(1)
  })

  it('should_renderNothing_when_thereIsDataToShow', () => {
    // given / when
    const { container } = render(
      <StatsFallback
        state={{ kind: 'ready', data: [], refreshing: false, staleSince: null, refreshFailed: false }}
        onRetry={vi.fn()}
      />,
    )

    // then
    expect(container).toBeEmptyDOMElement()
  })
})
