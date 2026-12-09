import { useId } from 'react'

/**
 * A labelled on/off row. `role="switch"` on a button: it acts at once rather than being submitted
 * later. A disabled switch stays focusable and says why through its description, so it uses
 * `aria-disabled` instead of `disabled`.
 */
export default function SwitchRow({ name, description, checked, disabled, onToggle }: {
  name: string
  description: string
  checked: boolean
  disabled: boolean
  onToggle: (next: boolean) => void
}) {
  const id = useId()
  return (
    <button
      type="button"
      role="switch"
      aria-checked={checked}
      aria-disabled={disabled}
      aria-labelledby={`${id}-name`}
      aria-describedby={`${id}-description`}
      onClick={() => { if (!disabled) onToggle(!checked) }}
      className="grid min-h-14 w-full grid-cols-[minmax(0,1fr)_52px] items-center gap-x-3 border-b border-line bg-surface px-5 py-2 text-left aria-disabled:cursor-default aria-disabled:opacity-60"
    >
      <span id={`${id}-name`} className="text-base font-semibold text-ink">{name}</span>
      <span id={`${id}-description`} className="col-start-1 text-[13px] text-ink-dim">{description}</span>
      <span
        aria-hidden="true"
        className={`relative col-start-2 row-span-2 row-start-1 h-7 w-[52px] border ${checked ? 'border-accent bg-accent-tint' : 'border-line-strong bg-ground'}`}
      >
        <span className={`absolute top-[3px] size-5 ${checked ? 'left-[27px] bg-accent' : 'left-[3px] bg-ink-dim'}`} />
      </span>
    </button>
  )
}
