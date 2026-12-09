import { useId, type ReactNode } from 'react'

interface FieldRenderProps {
  readonly id: string
  /** Undefined when there is nothing to describe, so no empty `aria-describedby` is emitted. */
  readonly describedBy: string | undefined
}

interface FieldProps {
  readonly label: string
  readonly quiet?: boolean
  readonly hint?: string
  readonly error?: string
  readonly children: (props: FieldRenderProps) => ReactNode
}

/**
 * The label / control / error triple, replacing the hand-rolled version in `SetRow`, both editors
 * and both auth screens.
 *
 * The control arrives as a render prop rather than as `children` so the field can hand it the ids
 * it owns. Cloning an arbitrary child to inject props would work until someone wraps their input
 * in a div.
 */
export default function Field({ label, hint, error, quiet = false, children }: FieldProps) {
  const id = useId()
  const hintId = `${id}-hint`
  const errorId = `${id}-error`

  const described = [hint !== undefined ? hintId : null, error !== undefined ? errorId : null]
    .filter((value): value is string => value !== null)
    .join(' ')

  return (
    <div className="flex flex-col gap-1">
      <label htmlFor={id} className={quiet ? 'text-sm text-ink-dim' : 'font-condensed text-xs font-semibold uppercase tracking-[0.08em] text-ink-dim'}>
        {label}
      </label>
      {children({ id, describedBy: described === '' ? undefined : described })}
      {hint !== undefined && (
        <p id={hintId} className="text-xs text-ink-dim">
          {hint}
        </p>
      )}
      {error !== undefined && (
        <p id={errorId} role="alert" className="text-xs font-semibold text-warn">
          {error}
        </p>
      )}
    </div>
  )
}
