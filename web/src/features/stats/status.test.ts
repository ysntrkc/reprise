import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'
import { z } from 'zod'
import { parseProblem, ProblemError } from '../../api/problem'
import { StatsSchemaError } from './schema'
import { STATS_MESSAGES, statsView, type QuerySnapshot } from './status'

const IDLE = {
  data: undefined,
  isPlaceholderData: false,
  fetchStatus: 'idle',
  isError: false,
  error: null,
  dataUpdatedAt: 0,
} as const

function snapshot<T>(overrides: Partial<QuerySnapshot<T>>): QuerySnapshot<T> {
  return { ...IDLE, ...overrides }
}

const problem = (status: number, detail?: string) =>
  new ProblemError(parseProblem(status, detail === undefined ? {} : { detail }))

/** A real `ZodError`, because that is what `StatsSchemaError` takes. */
function zodError(): z.ZodError {
  const result = z.object({ value: z.number() }).safeParse({})
  if (result.success) throw new Error('expected the parse to fail')
  return result.error
}

describe('statsView', () => {
  it('should_beLoading_when_theFirstFetchIsStillRunning', () => {
    // given / when / then
    expect(statsView(snapshot({ fetchStatus: 'fetching' }))).toEqual({ kind: 'loading' })
  })

  it('should_needAConnection_when_thereIsNoDataAndTheFetchIsPaused', () => {
    // given / when / then: networkMode 'online' pauses rather than fails, and that is the one
    // state that means "this device has never loaded this chart" (spec §6).
    expect(statsView(snapshot({ fetchStatus: 'paused' }))).toEqual({ kind: 'needs-connection' })
  })

  it('should_beReadyAndStale_when_dataIsCachedAndTheFetchIsPaused', () => {
    // given / when
    const state = statsView(snapshot({ data: 'chart', fetchStatus: 'paused', dataUpdatedAt: 1_000 }))

    // then: offline with something loaded earlier this launch — shown, stamped, not refreshing
    expect(state).toEqual({
      kind: 'ready',
      data: 'chart',
      refreshing: false,
      staleSince: 1_000,
      refreshFailed: false,
    })
  })

  it('should_beReadyAndRefreshing_when_dataIsOnScreenAndAFetchIsRunning', () => {
    // given / when
    const state = statsView(snapshot({ data: 'chart', fetchStatus: 'fetching', dataUpdatedAt: 1_000 }))

    // then: the previous render stays, dimmed; no "as of" stamp, because it is being refreshed now
    expect(state).toEqual({
      kind: 'ready',
      data: 'chart',
      refreshing: true,
      staleSince: null,
      refreshFailed: false,
    })
  })

  it('should_keepTheDataAndFlagTheFailure_when_aRefreshFailedWithDataOnScreen', () => {
    // given / when
    const state = statsView(
      snapshot({ data: 'chart', isError: true, error: problem(503), dataUpdatedAt: 1_000 }),
    )

    // then: the numbers stay, with the stamp and a retry (spec §6)
    expect(state).toEqual({
      kind: 'ready',
      data: 'chart',
      refreshing: false,
      staleSince: 1_000,
      refreshFailed: true,
    })
  })

  it('should_needAConnection_when_theOnlyDataIsAPlaceholderAndTheFetchIsPaused', () => {
    // given / when: a paused placeholder is the PREVIOUS metric's data — showing it under this
    // metric's name would be a lie, and there is nothing else to show
    const state = statsView(
      snapshot({ data: 'other metric', isPlaceholderData: true, fetchStatus: 'paused' }),
    )

    // then
    expect(state).toEqual({ kind: 'needs-connection' })
  })

  it('should_beReadyAndRefreshing_when_aPlaceholderIsShownWhileFetching', () => {
    // given / when: same-exercise metric switch — the old chart stays, dimmed, until the new lands
    const state = statsView(
      snapshot({ data: 'previous', isPlaceholderData: true, fetchStatus: 'fetching' }),
    )

    // then
    expect(state).toMatchObject({ kind: 'ready', data: 'previous', refreshing: true })
  })

  it('should_reportNotFound_when_theServerAnswered404', () => {
    // given / when / then: a 404 is "not yours / no such exercise", never "no history"
    expect(statsView(snapshot({ isError: true, error: problem(404) }))).toEqual({ kind: 'not-found' })
  })

  it('should_reportTheUnreadableMessage_when_theResponseFailedTheSchema', () => {
    // given / when
    const state = statsView(snapshot({ isError: true, error: new StatsSchemaError('progression', zodError()) }))

    // then: never the zod issue list, which names fields the user has no idea about
    expect(state).toEqual({ kind: 'failed', message: STATS_MESSAGES.UNREADABLE })
  })

  it('should_reportTheUnreachableMessage_when_theFetchRejectedAtTheNetwork', () => {
    // given / when: fetch rejects with a TypeError when no response arrived at all — captive
    // gym Wi-Fi, where the browser still believes it is online
    const state = statsView(snapshot({ isError: true, error: new TypeError('Failed to fetch') }))

    // then
    expect(state).toEqual({ kind: 'failed', message: STATS_MESSAGES.UNREACHABLE })
  })

  it('should_reportTheProblemsDetail_when_theServerAnsweredAnotherProblem', () => {
    // given / when
    const state = statsView(snapshot({ isError: true, error: problem(500, 'The database is asleep.') }))

    // then
    expect(state).toEqual({ kind: 'failed', message: 'The database is asleep.' })
  })

  it('should_fallBackToTheUnreachableMessage_when_theRejectionIsNotAnError', () => {
    // given / when: nothing thrown in this app does this; a message of "undefined" on screen is
    // the failure mode being refused
    const state = statsView(snapshot({ isError: true, error: 'boom' }))

    // then
    expect(state).toEqual({ kind: 'failed', message: STATS_MESSAGES.UNREACHABLE })
  })
})

type CaseError =
  | { tag: 'problem-404' | 'schema' | 'network' | 'other' }
  | { tag: 'problem'; status: number; detail: string }

type StatusCase = {
  name: string
  snapshot: Omit<QuerySnapshot<string>, 'data' | 'error'> & {
    data?: string
    error?: CaseError
    online: boolean
  }
  expected: unknown
}

function caseError(error: CaseError | undefined): Error | null {
  switch (error?.tag) {
    case 'problem-404': return problem(404)
    case 'problem': return problem(error.status, error.detail)
    case 'schema': return new StatsSchemaError('progression', zodError())
    case 'network': return new TypeError('Failed to fetch')
    case 'other': return new Error('boom')
    default: return null
  }
}

describe('contract/stats-view.json', () => {
  const cases = JSON.parse(readFileSync(join(import.meta.dirname, '../../../../contract/stats-view.json'), 'utf8')) as Record<string, StatusCase[]>
  it.each(cases.statsView!)('statsView: $name', ({ snapshot: { online, data, error, ...query }, expected }) => {
    expect(statsView({ ...query, data, error: caseError(error) }, online)).toEqual(expected)
  })
  it.each(cases.STATS_MESSAGES!)('STATS_MESSAGES: $name', (c) => {
    expect(STATS_MESSAGES).toEqual(c.expected)
  })
})
