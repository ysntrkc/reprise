import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import Button from './Button'
import { TOUCH_MIN_CLASS } from './touch'

describe('Button', () => {
  it('should_renderAsAButton_when_givenALabel', () => {
    render(<Button>Duplicate</Button>)
    expect(screen.getByRole('button', { name: 'Duplicate' })).toBeInTheDocument()
  })

  it.each(['primary', 'secondary', 'ghost'] as const)(
    'should_meetTheTouchFloor_when_variant_%s',
    (variant) => {
      // The floor is a token, and this is the class that carries it. `index.css.test.ts` asserts
      // the class maps to --reprise-touch-min: 44px, so between the two the real size is pinned.
      render(<Button variant={variant}>Go</Button>)
      expect(screen.getByRole('button')).toHaveClass(TOUCH_MIN_CLASS)
    },
  )

  it('should_defaultToPrimary_when_noVariantIsGiven', () => {
    // Asserted through `data-variant` rather than the utility class it maps to: the mapping is an
    // implementation detail the restyle may change, the default is not.
    render(<Button>Save</Button>)
    expect(screen.getByRole('button')).toHaveAttribute('data-variant', 'primary')
  })

  it('should_callTheHandler_when_clicked', async () => {
    const onClick = vi.fn()
    render(<Button onClick={onClick}>Save</Button>)
    await userEvent.click(screen.getByRole('button'))
    expect(onClick).toHaveBeenCalledOnce()
  })

  it('should_notCallTheHandler_when_disabled', async () => {
    const onClick = vi.fn()
    render(
      <Button disabled onClick={onClick}>
        Save
      </Button>,
    )
    await userEvent.click(screen.getByRole('button'))
    expect(onClick).not.toHaveBeenCalled()
  })

  it('should_defaultToTypeButton_when_insideAForm', () => {
    // An unspecified `type` inside a form submits it. Every accidental-submit bug starts here.
    render(<Button>Add set</Button>)
    expect(screen.getByRole('button')).toHaveAttribute('type', 'button')
  })

  it('should_honourAnExplicitType_when_givenOne', () => {
    render(<Button type="submit">Sign in</Button>)
    expect(screen.getByRole('button')).toHaveAttribute('type', 'submit')
  })

  it('should_keepCallerClasses_when_givenAClassName', () => {
    render(<Button className="w-full">Save</Button>)
    const button = screen.getByRole('button')
    expect(button).toHaveClass('w-full')
    expect(button).toHaveClass(TOUCH_MIN_CLASS)
  })

  it('should_fillWithTheAccent_when_primary', () => {
    render(<Button>Save</Button>)
    expect(screen.getByRole('button')).toHaveClass('bg-accent-bg', 'text-accent-ink')
  })

  it('should_outlineWithTheStrongLine_when_secondary', () => {
    render(<Button variant="secondary">Cancel</Button>)
    const button = screen.getByRole('button')
    expect(button).toHaveClass('bg-transparent', 'border-line-strong', 'text-ink')
  })

  it('should_beDimAndFlat_when_ghost', () => {
    render(<Button variant="ghost">Skip</Button>)
    expect(screen.getByRole('button')).toHaveClass('bg-transparent', 'text-ink-dim')
  })

  it('should_beRaisedAndMuted_when_disabled', () => {
    render(<Button disabled>Save</Button>)
    const button = screen.getByRole('button')
    expect(button).toHaveClass('disabled:bg-raise', 'disabled:text-ink-mute')
    expect(button.className).not.toMatch(/opacity/)
  })

  it('should_beFiftySixTall_when_sizeIsLg', () => {
    render(<Button size="lg">Save equipment</Button>)
    expect(screen.getByRole('button')).toHaveClass('min-h-14')
  })

  it('should_notForceHeight_when_sizeIsMd', () => {
    render(<Button>Save</Button>)
    expect(screen.getByRole('button')).not.toHaveClass('min-h-14')
  })
})
