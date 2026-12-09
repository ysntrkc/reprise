import { render, screen, waitFor } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { FALLBACK_WIDTH, useContainerWidth } from './useContainerWidth'

function Probe() {
  const { ref, width } = useContainerWidth<HTMLDivElement>()
  return (
    <div ref={ref}>
      <span>{width}</span>
    </div>
  )
}

/** Reports one width to whoever observes, so the update path can be driven in jsdom. */
class StubResizeObserver {
  constructor(private readonly callback: ResizeObserverCallback) {}
  observe() {
    this.callback(
      [{ contentRect: { width: 520 } } as ResizeObserverEntry],
      this,
    )
  }
  unobserve() {}
  disconnect() {}
}

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('useContainerWidth', () => {
  it('should_useTheFallbackWidth_when_thereIsNoResizeObserver', () => {
    // given / when: jsdom has none, and a chart measured at 0 would draw nothing at all
    render(<Probe />)

    // then
    expect(screen.getByText(String(FALLBACK_WIDTH))).toBeInTheDocument()
  })

  it('should_useTheObservedWidth_when_theContainerIsMeasured', async () => {
    // given
    vi.stubGlobal('ResizeObserver', StubResizeObserver)

    // when
    render(<Probe />)

    // then: the real browser path — the SVG is drawn at the container's own width rather than
    // scaled through a viewBox, which would stretch the axis text with it
    await waitFor(() => expect(screen.getByText('520')).toBeInTheDocument())
  })
})
