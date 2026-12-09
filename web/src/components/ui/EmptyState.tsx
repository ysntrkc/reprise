import type { ReactNode } from 'react'

interface EmptyStateProps {
  readonly title: string
  /** An empty screen is an invitation to act; give it the action where one exists. */
  readonly action?: ReactNode
}

export default function EmptyState({ title, action }: EmptyStateProps) {
  return (
    <div className="flex flex-col items-center gap-3 border border-dashed border-ink-mute px-4 py-10 text-center">
      <p className="text-base text-ink-dim">{title}</p>
      {action}
    </div>
  )
}
