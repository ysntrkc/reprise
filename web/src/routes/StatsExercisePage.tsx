import { useState } from 'react'
import { Link, useParams, useSearchParams } from 'react-router'
import MetricSwitch from '../components/stats/MetricSwitch'
import ProgressionPanel from '../components/stats/ProgressionPanel'
import RangeControl from '../components/stats/RangeControl'
import RecordList from '../components/stats/RecordList'
import { StaleNotice, StatsFallback, UnsyncedNotice } from '../components/stats/StatsNotices'
import { TOUCH_MIN_CLASS } from '../components/ui/touch'
import StrengthAfterBreakCard from '../features/recovery/StrengthAfterBreakCard'
import { useStrengthAfterBreak } from '../features/recovery/useStrengthAfterBreak'
import { todayIn } from '../features/stats/dates'
import { METRIC_LABELS, offeredMetrics, resolveMetric, writeMetric } from '../features/stats/metrics'
import { useExerciseRecords, useProgression } from '../features/stats/queries'
import { queryBounds, rangeFromParams, writeRange, type StatsRange } from '../features/stats/range'
import type { MetricType, PersonalRecord, Progression } from '../features/stats/schema'
import { STATS_MESSAGES, useStatsView, type StatsState } from '../features/stats/status'
import { useUnsyncedSessions } from '../features/stats/useUnsyncedSessions'
import { isUuid } from '../lib/uuidv7'

const BACK_TO_BOARD = 'All stats'
const BACK_LINK_CLASS = `${TOUCH_MIN_CLASS} inline-flex items-center text-sm text-ink-dim underline`

type ReadyState<T> = Extract<StatsState<T>, { readonly kind: 'ready' }>
type SearchParamsSetter = ReturnType<typeof useSearchParams>[1]

/** The series a selection belongs to. A different one resets the hero to the latest point. */
const seriesKey = (exerciseId: string, metric: MetricType | null, range: StatsRange): string =>
  `${exerciseId}|${metric ?? ''}|${range.kind === 'custom' ? `${range.from}:${range.to}` : range.preset}`

function staleSummary(states: readonly StatsState<unknown>[]) {
  const times = states.flatMap((state) =>
    state.kind === 'ready' && state.staleSince !== null ? [state.staleSince] : [])
  if (times.length === 0) return null
  return {
    since: Math.min(...times),
    failed: states.some((state) => state.kind === 'ready' && state.refreshFailed),
  }
}

function ExerciseHeader({ name }: { readonly name: string }) {
  return (
    <header className="mb-4 flex flex-col gap-1">
      <Link to="/stats" className={BACK_LINK_CLASS}>{BACK_TO_BOARD}</Link>
      <h1 className="font-condensed text-[31px] font-bold">{name}</h1>
    </header>
  )
}

function StatsControls({
  metric, offered, range, onMetric, onRange,
}: {
  readonly metric: MetricType | null
  readonly offered: readonly MetricType[]
  readonly range: StatsRange
  readonly onMetric: (metric: MetricType) => void
  readonly onRange: (range: StatsRange) => void
}) {
  return (
    <>
      <RangeControl range={range} onChange={onRange} />
      {metric !== null && <MetricSwitch offered={offered} metric={metric} onChange={onMetric} />}
    </>
  )
}

function ProgressionResult({
  state, selectedIndex, onSelect, onRetry,
}: {
  readonly state: StatsState<Progression>
  readonly selectedIndex: number
  readonly onSelect: (index: number) => void
  readonly onRetry: () => void
}) {
  if (state.kind !== 'ready') return <StatsFallback state={state} onRetry={onRetry} />
  if (state.data.points.length === 0) {
    return <p className="py-6 text-base text-ink-dim">{STATS_MESSAGES.EMPTY_RANGE}</p>
  }
  return (
    <ProgressionPanel
      progression={state.data}
      metricLabel={METRIC_LABELS[state.data.metric]}
      selectedIndex={selectedIndex}
      onSelect={onSelect}
      dimmed={state.refreshing}
    />
  )
}

function ProgressionSelection({
  state, onRetry,
}: {
  readonly state: StatsState<Progression>
  readonly onRetry: () => void
}) {
  const [selection, setSelection] = useState<number | null>(null)
  const points = state.kind === 'ready' ? state.data.points : []
  const selectedIndex = selection !== null && selection < points.length ? selection : points.length - 1

  return (
    <ProgressionResult
      state={state}
      selectedIndex={selectedIndex}
      onSelect={setSelection}
      onRetry={onRetry}
    />
  )
}

interface ExerciseStatsProps {
  readonly id: string
  readonly recordsState: ReadyState<PersonalRecord[]>
  readonly params: URLSearchParams
  readonly setParams: SearchParamsSetter
  readonly retryRecords: () => void
}

function ExerciseStats({
  id, recordsState, params, setParams, retryRecords,
}: ExerciseStatsProps) {
  const offered = offeredMetrics(recordsState.data)
  const metric = resolveMetric(params.get('metric'), offered)
  const range = rangeFromParams(params)
  const query = metric === null
    ? null
    : { exerciseId: id, metric, ...queryBounds(range, todayIn(new Date())) }
  const progression = useProgression(query)
  const progressionState = useStatsView(progression)
  const key = seriesKey(id, metric, range)
  const retryProgression = () => void progression.refetch()
  const stale = staleSummary([recordsState, progressionState])
  const retryStale = () => {
    if (recordsState.refreshFailed) retryRecords()
    if (progressionState.kind === 'ready' && progressionState.refreshFailed) retryProgression()
  }

  return (
    <>
      {metric !== null && (
        <StatsControls
          metric={metric}
          offered={offered}
          range={range}
          onMetric={(next) => setParams(writeMetric(params, next, offered), { replace: true })}
          onRange={(next) => setParams(writeRange(params, next), { replace: true })}
        />
      )}
      {stale !== null && <StaleNotice {...stale} onRetry={retryStale} />}
      {metric !== null && <ProgressionSelection key={key} state={progressionState} onRetry={retryProgression} />}
      <RecordList records={recordsState.data} dimmed={recordsState.refreshing} />
    </>
  )
}

function EmptyHistory({ state, onRetry }: { readonly state: ReadyState<PersonalRecord[]>; readonly onRetry: () => void }) {
  const stale = staleSummary([state])
  return (
    <>
      {stale !== null && <StaleNotice {...stale} onRetry={onRetry} />}
      <p className="py-6 text-base text-ink-dim">{STATS_MESSAGES.NO_HISTORY}</p>
    </>
  )
}

function InvalidExercise() {
  return (
    <main className="px-5 py-4">
      <p className="mb-3 text-base text-ink-dim">{STATS_MESSAGES.NOT_FOUND}</p>
      <Link to="/stats" className={BACK_LINK_CLASS}>{BACK_TO_BOARD}</Link>
    </main>
  )
}

export default function StatsExercisePage() {
  const { exerciseId } = useParams()
  const [params, setParams] = useSearchParams()
  const id = exerciseId !== undefined && isUuid(exerciseId) ? exerciseId.toLowerCase() : null
  const records = useExerciseRecords(id)
  const recordsState = useStatsView(records)
  const unsynced = useUnsyncedSessions()
  const afterBreak = useStrengthAfterBreak(id)
  const retryRecords = () => void records.refetch()

  if (id === null) return <InvalidExercise />
  const name = records.data?.[0]?.exerciseName ?? 'Stats'

  return (
    <main className="px-5 py-4">
      <ExerciseHeader name={name} />
      <UnsyncedNotice count={unsynced} />
      <StrengthAfterBreakCard estimate={afterBreak} />
      {recordsState.kind !== 'ready' ? (
        <StatsFallback state={recordsState} onRetry={retryRecords} />
      ) : recordsState.data.length === 0 ? (
        <EmptyHistory state={recordsState} onRetry={retryRecords} />
      ) : (
        <ExerciseStats
          id={id}
          recordsState={recordsState}
          params={params}
          setParams={setParams}
          retryRecords={retryRecords}
        />
      )}
    </main>
  )
}
