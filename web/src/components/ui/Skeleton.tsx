interface SkeletonProps {
  readonly label?: string
  readonly rows?: number
}

/**
 * Replaces `<p className="p-4">Loading…</p>`. The bars are `bg-raise`, a value step rather than a
 * shimmer: motion only ever answers a user action (spec §5 rule 4), and a load is not one.
 */
export default function Skeleton({ label = 'Loading', rows = 1 }: SkeletonProps) {
  return (
    <div role="status" aria-label={label} className="flex flex-col gap-2 p-4">
      {Array.from({ length: rows }, (_, index) => (
        <div key={index} data-skeleton-row className="h-4 rounded-control bg-raise" />
      ))}
    </div>
  )
}
