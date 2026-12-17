import { render } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import Icon, { ICON_NAMES } from './Icon'

describe('Icon', () => {
  it.each(ICON_NAMES)('should_drawAnInheritedColourHiddenSvg_when_name_%s', (name) => {
    const { container } = render(<Icon name={name} className="size-5" />)
    const svg = container.querySelector('svg')
    expect(svg).toHaveAttribute('aria-hidden', 'true')
    expect(svg).toHaveAttribute('stroke', 'currentColor')
    expect(svg).toHaveAttribute('fill', 'none')
    expect(svg).toHaveAttribute('stroke-width', '2')
    expect(svg).toHaveAttribute('stroke-linecap', 'square')
    expect(svg).toHaveAttribute('viewBox', '0 0 24 24')
    expect(svg).toHaveClass('size-5')
    expect(svg?.children.length).toBeGreaterThan(0)
  })

  it('should_offerDesignSystemAndSessionIcons', () => {
    expect([...ICON_NAMES].sort()).toEqual(
      ['balance', 'check', 'chevron', 'exercises', 'history', 'info', 'offline', 'plates', 'settings', 'stats', 'swap', 'timer', 'train', 'warn'],
    )
  })
})
