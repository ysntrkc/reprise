import type { OutboxMutation } from '../../db/schema'

export function symptomQueuedAt(
  retained: string,
  parents: readonly (OutboxMutation | undefined)[],
): string {
  const isMutation = (row: OutboxMutation | undefined): row is OutboxMutation => row !== undefined
  const definedParents = parents.filter(isMutation)
  const timestamps = definedParents.map((row) => Date.parse(row.queuedAt))
  const newestParent = Math.max(...timestamps, Number.NEGATIVE_INFINITY)
  const candidate = Math.max(Date.parse(retained), newestParent + 1)
  return new Date(candidate).toISOString()
}
