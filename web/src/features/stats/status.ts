import { useOnline } from '../../api/online'
import { ProblemError } from '../../api/problem'
import { StatsSchemaError } from './schema'

/** Every sentence this feature can put on screen in place of data. Spec §6, and the plan's copy table. */
export const STATS_MESSAGES = {
  NEEDS_CONNECTION: 'Stats need a connection.',
  UNREACHABLE: "Couldn't reach Reprise.",
  NOT_FOUND: 'No stats for this exercise.',
  NO_HISTORY: 'No sessions logged yet.',
  EMPTY_RANGE: 'No sessions in this range.',
  UNREADABLE: "Reprise sent stats this version can't read.",
  RETRY: 'Retry',
} as const

export type StatsState<T> =
  | { readonly kind: 'loading' }
  | { readonly kind: 'needs-connection' }
  | { readonly kind: 'not-found' }
  | { readonly kind: 'failed'; readonly message: string }
  | {
      readonly kind: 'ready'
      readonly data: T
      readonly refreshing: boolean
      /** The query's fetched-at instant, only when what is on screen is not current. */
      readonly staleSince: number | null
      readonly refreshFailed: boolean
    }

/**
 * The part of a `UseQueryResult` this mapping reads — declared structurally so the function is a
 * pure unit test away from React, and a `UseQueryResult` is assignable to it as it stands.
 */
export type QuerySnapshot<T> = {
  readonly data: T | undefined
  readonly isPlaceholderData: boolean
  readonly fetchStatus: 'fetching' | 'paused' | 'idle'
  readonly isError: boolean
  readonly error: unknown
  readonly dataUpdatedAt: number
}

function failureOf(error: unknown): StatsState<never> {
  // Order matters: both subclasses below are `Error`s, and a 404 is a ProblemError too.
  if (error instanceof ProblemError && error.problem.status === 404) return { kind: 'not-found' }
  if (error instanceof StatsSchemaError) return { kind: 'failed', message: STATS_MESSAGES.UNREADABLE }
  if (error instanceof TypeError) return { kind: 'failed', message: STATS_MESSAGES.UNREACHABLE }
  if (error instanceof ProblemError) return { kind: 'failed', message: error.problem.detail }
  return { kind: 'failed', message: STATS_MESSAGES.UNREACHABLE }
}

/**
 * One query's state as one of the situations spec §6 tables.
 *
 * Placeholder data is the subtle case. While a fetch is running it is the previous metric's chart
 * held on screen so the layout does not jump; while the fetch is *paused* there is no fetch coming,
 * so it would sit under another metric's name indefinitely — offline with nothing of this query's
 * own is "needs a connection", not "here is a chart".
 */
export function statsView<T>(query: QuerySnapshot<T>, online = true): StatsState<T> {
  const offline = !online || query.fetchStatus === 'paused'
  const strandedPlaceholder = query.isPlaceholderData && offline

  if (query.data !== undefined && !strandedPlaceholder) {
    const stale = offline || query.isError
    return {
      kind: 'ready',
      data: query.data,
      refreshing: query.fetchStatus === 'fetching',
      staleSince: stale ? query.dataUpdatedAt : null,
      refreshFailed: query.isError,
    }
  }

  if (offline) return { kind: 'needs-connection' }
  if (query.isError) return failureOf(query.error)
  return { kind: 'loading' }
}

/** React's query observer does not emit for an idle query when connectivity alone changes. */
export function useStatsView<T>(query: QuerySnapshot<T>): StatsState<T> {
  return statsView(query, useOnline())
}
