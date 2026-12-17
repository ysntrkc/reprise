import { useWeightUnit } from '../features/units/UnitProvider'
import { Link } from 'react-router'
import { StaleNotice, StatsFallback, UnsyncedNotice } from '../components/stats/StatsNotices'
import EmptyState from '../components/ui/EmptyState'
import Icon from '../components/ui/Icon'
import { TOUCH_MIN_CLASS } from '../components/ui/touch'
import { formatIsoDay } from '../features/stats/dates'
import { formatRecordValue } from '../features/stats/format'
import { boardRows, RECORD_LABELS } from '../features/stats/metrics'
import { useAllRecords } from '../features/stats/queries'
import { useStatsView } from '../features/stats/status'
import { useUnsyncedSessions } from '../features/stats/useUnsyncedSessions'

const BOARD_EMPTY = 'No records yet — complete a session and your bests appear here.'

const STATS_LINK_CLASS = `${TOUCH_MIN_CLASS} ` +
  'flex w-full items-center justify-between gap-3 border-b border-line bg-surface px-5 py-4 text-ink'

/**
 * The records board — every exercise the caller has history for, which is also the index of what
 * is worth charting (spec S2). One request, no new endpoint.
 */
export default function StatsPage() {
  const weightUnit = useWeightUnit()
  const records = useAllRecords()
  const state = useStatsView(records)
  const unsynced = useUnsyncedSessions()

  // Always enabled, so `refetch` is always legal here — unlike a `skipToken` query, which
  // TanStack Query 5 rejects into an error state when refetched.
  const retry = () => {
    void records.refetch()
  }

  const rows = state.kind === 'ready' ? boardRows(state.data) : []

  return (
    <main className="px-5 py-4">
      <h1 className="mb-4 font-condensed text-[31px] font-bold">Stats</h1>
      <nav aria-label="Stats areas" className="-mx-5 mb-6 border-t border-line">
        {([
          ['/stats/balance', 'Muscle balance', 'Hard sets per muscle, per week', 'balance'],
          ['/stats/recovery', 'Recovery', 'See which muscles are ready to train.', 'stats'],
          ['/stats/measurements', 'Body measurements', 'Weight, body fat and tape'],
          ['/stats/symptoms', 'Symptom diary', 'Pain and niggles · private'],
        ] as const).map(([to, label, description, icon]) => (
          <Link key={to} to={to} aria-label={label} aria-describedby={`stats-detail-${to.split('/').at(-1)}`} className={STATS_LINK_CLASS}>
            {icon && <Icon name={icon} className="size-5 shrink-0 text-ink-dim" />}
            <span className="flex-1"><span className="block text-base font-semibold">{label}</span><span id={`stats-detail-${to.split('/').at(-1)}`} className="block text-[13px] text-ink-dim">{description}</span></span>
            <Icon name="chevron" className="size-4 shrink-0 -rotate-90 text-ink-dim" />
          </Link>
        ))}
      </nav>
      <div className="mb-3 flex items-center justify-between"><h2 className="text-xs uppercase tracking-widest text-ink-dim">Records</h2><span className="font-condensed text-sm text-ink-dim">Newest first</span></div>
      <UnsyncedNotice count={unsynced} />
      <StatsFallback state={state} onRetry={retry} />

      {state.kind === 'ready' && (
        <>
          {state.staleSince !== null && (
            <StaleNotice since={state.staleSince} failed={state.refreshFailed} onRetry={retry} />
          )}
          {rows.length === 0 ? (
            <EmptyState title={BOARD_EMPTY} />
          ) : (
            <ul className={`-mx-5 border-t border-line ${state.refreshing ? 'opacity-60' : ''}`}>
              {rows.map((row) => (
                <li key={row.exerciseId}>
                  <Link
                    to={`/stats/${row.exerciseId}`}
                    className={`${TOUCH_MIN_CLASS} flex items-center justify-between gap-3 border-b border-line bg-surface px-5 py-4`}
                  >
                    <span className="flex min-w-0 flex-col">
                      <span className="truncate text-base font-semibold text-ink">{row.exerciseName}</span>
                      <span className="text-[13px] text-ink-mute">{formatIsoDay(row.latestAchievedOn)}</span>
                    </span>
                    <span className="flex shrink-0 items-center gap-2">
                      <span className="grid justify-items-end gap-1">{row.headline.map((record) => (
                        <span key={record.recordType} className="text-right font-condensed text-[15px] font-semibold tabular-nums text-ink">
                          <span className="mr-1 text-[11px] uppercase tracking-wider text-ink-dim">{RECORD_LABELS[record.recordType]}</span>{' '}
                          {formatRecordValue(record, weightUnit)}
                        </span>
                      ))}</span>
                      <span aria-hidden="true" className="text-xl text-ink-mute">›</span>
                    </span>
                  </Link>
                </li>
              ))}
            </ul>
          )}
        </>
      )}
    </main>
  )
}
