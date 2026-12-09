import type { ButtonHTMLAttributes, ReactNode } from 'react'
import { TOUCH_MIN_CLASS } from './touch'

export type ButtonVariant = 'primary' | 'secondary' | 'ghost'

const VARIANT_CLASSES: Readonly<Record<ButtonVariant, string>> = {
  // The primary button is chalk on iron: the accent, which in the default preset is the ink.
  primary: 'bg-accent-bg text-accent-ink',
  secondary: 'bg-transparent text-ink border border-line-strong',
  ghost: 'bg-transparent text-ink-dim',
} as const

export type ButtonSize = 'md' | 'lg'

// `lg` is the one-handed footer action (56px); it replaces the 44px floor rather than stacking on it.
const SIZE_CLASSES: Readonly<Record<ButtonSize, string>> = {
  md: TOUCH_MIN_CLASS,
  lg: 'min-h-14 min-w-touch',
} as const

interface ButtonProps extends ButtonHTMLAttributes<HTMLButtonElement> {
  readonly variant?: ButtonVariant
  readonly size?: ButtonSize
  readonly children: ReactNode
}

export default function Button({
  variant = 'primary',
  size = 'md',
  className = '',
  type,
  children,
  ...rest
}: ButtonProps) {
  return (
    <button
      // An unspecified `type` inside a form submits it, which is a bug every time it is not
      // intended. Callers that want a submit say so.
      type={type ?? 'button'}
      data-variant={variant}
      className={`${SIZE_CLASSES[size]} rounded-control px-4 text-base font-semibold ${VARIANT_CLASSES[variant]} disabled:border-transparent disabled:bg-raise disabled:text-ink-mute ${className}`}
      {...rest}
    >
      {children}
    </button>
  )
}
