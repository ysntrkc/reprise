import { Link } from 'react-router'
import { useState } from 'react'
import Button from '../../components/ui/Button'
import Skeleton from '../../components/ui/Skeleton'
import { readLocal, writeLocal } from '../../theme/storage'
import type { BalanceWindow, RankedMuscle } from './balance'
import { muscleLabel } from './muscles'
import { useBalance } from './useBalance'

const STORAGE_KEY = 'reprise.balance.window'
const SPANS: readonly { span: BalanceWindow; label: string }[] = [
  { span: 7, label: '7 days' },
  { span: 28, label: '28 days' },
]

// A remembered view is a per-viewer convenience; a blocked or empty store simply means 7 days.
const readSpan = (): BalanceWindow => readLocal(STORAGE_KEY) === '28' ? 28 : 7

const perWeek = (value: number): string => value.toFixed(1)

function Bars({ ranked }: { ranked: readonly RankedMuscle[] }) {
  const top = ranked[0]?.setsPerWeek ?? 0
  return (
    <ul aria-label="Sets per week by muscle" className="mb-4 flex flex-col gap-2">
      {ranked.map((row, index) => (
        <li key={row.muscle} className="flex min-h-9 items-center gap-2 text-[15px] text-ink">
          <span className="w-28 shrink-0">{muscleLabel(row.muscle)}</span>
          <span className="h-3 flex-1 border border-line bg-surface">
            <span
              data-testid="balance-bar"
              className={`block h-3 ${index === 0 ? 'bg-ink' : 'bg-ink-dim'}`}
              style={{ width: `${String(top === 0 ? 0 : Math.round((row.setsPerWeek / top) * 100))}%` }}
            />
          </span>
          <span className="w-10 shrink-0 text-right font-condensed text-lg tabular-nums">{perWeek(row.setsPerWeek)}</span>
        </li>
      ))}
    </ul>
  )
}

export default function BalancePage({ now }: { now?: () => Date }) {
  const [span, setSpan] = useState<BalanceWindow>(readSpan)
  const state = useBalance(span, now)

  const choose = (next: BalanceWindow) => {
    setSpan(next)
    // Not remembered when storage refuses; the choice still applies to this visit.
    writeLocal(STORAGE_KEY, String(next))
  }

  return (
    <main className="px-5 py-4">
      <Link to="/stats" className="mb-2 inline-flex min-h-11 items-center text-sm text-ink-dim">‹ Stats</Link>
      <h1 className="mb-4 font-condensed text-[31px] font-bold">Muscle balance</h1>
      <div role="group" aria-label="Window" className="mb-2 grid grid-cols-2 border border-line">
        {SPANS.map((option) => (
          <Button key={option.span} variant="ghost" className={span === option.span ? 'border-b-2 border-accent bg-accent-tint text-ink' : 'text-ink-dim'} aria-pressed={span === option.span} onClick={() => choose(option.span)}>
            {option.label}
          </Button>
        ))}
      </div>
      <p className="mb-4 text-xs text-ink-dim">{span === 7 ? 'Sets per week' : 'Four-week average, sets per week'}</p>
      {state.status === 'LOADING' ? (
        <Skeleton label="Loading balance" rows={4} />
      ) : (
        <>
          {state.balance.sessionsCounted === 0 ? (
            <p className="mb-4 text-sm text-ink-dim">No completed sessions in this window</p>
          ) : (
            <>
              <Bars ranked={state.balance.ranked} />
              {state.balance.notTrained.length > 0 && (
                <section className="mb-4">
                  <div className="mb-2 flex items-center justify-between"><h2 className="text-xs uppercase tracking-widest text-ink-dim">Not trained</h2><span className="font-condensed text-sm text-ink-dim">{state.balance.notTrained.length} of 17</span></div>
                  <ul aria-label="Not trained" className="flex flex-wrap gap-x-3 gap-y-1 text-sm text-ink-dim">
                    {state.balance.notTrained.map((muscle) => <li key={muscle} className="border border-dashed border-line px-2 py-1">{muscleLabel(muscle)}</li>)}
                  </ul>
                </section>
              )}
              {state.balance.unattributedSetsPerWeek > 0 && (
                <p className="mb-4 text-sm text-ink-dim">
                  {`${perWeek(state.balance.unattributedSetsPerWeek)} sets per week not attributed to a muscle`}
                </p>
              )}
            </>
          )}
          <p className="text-xs text-ink-dim">
            {state.lastPulledAt == null
              ? "From this phone's data, not yet synced"
              : `From this phone's data, last synced ${new Date(state.lastPulledAt).toLocaleString()}`}
          </p>
        </>
      )}
    </main>
  )
}
