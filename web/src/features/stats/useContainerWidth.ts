import { useEffect, useRef, useState, type RefObject } from 'react'

/**
 * A phone's content width, near enough, for the environments that cannot measure: jsdom has no
 * `ResizeObserver`, and a chart laid out at width 0 has every point stacked on the y axis.
 */
export const FALLBACK_WIDTH = 360

/**
 * The container's own width.
 *
 * Measured rather than expressed as a `viewBox` with `preserveAspectRatio`: a scaled viewBox
 * stretches the axis labels along with the plot, and axis text is the one thing on the chart that
 * has to stay at the type scale (spec §5).
 */
export function useContainerWidth<T extends HTMLElement>(): {
  ref: RefObject<T | null>
  width: number
} {
  const ref = useRef<T | null>(null)
  const [width, setWidth] = useState(FALLBACK_WIDTH)

  useEffect(() => {
    const element = ref.current
    if (element === null || typeof ResizeObserver === 'undefined') return

    const observer = new ResizeObserver((entries) => {
      const entry = entries[0]
      // A zero width is a hidden container, not a measurement; keeping the last real one avoids
      // a collapse-and-restore flicker when a tab is switched away and back.
      if (entry !== undefined && entry.contentRect.width > 0) setWidth(entry.contentRect.width)
    })
    observer.observe(element)
    return () => {
      observer.disconnect()
    }
  }, [])

  return { ref, width }
}
