import { useState } from 'react'
import { Link } from 'react-router'
import Icon from '../../components/ui/Icon'
import Skeleton from '../../components/ui/Skeleton'
import { TOUCH_MIN_CLASS } from '../../components/ui/touch'
import { muscleLabel } from '../balance/muscles'
import { useWeightUnit } from '../units/UnitProvider'
import { formatTonnage, formatWeight, type WeightUnit } from '../units/units'
import type { MuscleRecovery } from './recovery'
import RecoveryBodyMap from './RecoveryBodyMap'
import RecoveryStatus from './RecoveryStatus'
import { useRecovery } from './useRecovery'

const rowId = (muscle: string) => `recovery-row-${muscle.replaceAll(' ', '-')}`

function MuscleRow({ row, selected, unit, onSelect }: {
  row: MuscleRecovery; selected: boolean; unit: WeightUnit; onSelect: () => void
}) {
  return (
    <button
      id={rowId(row.muscle)} type="button" aria-pressed={selected} onClick={onSelect}
      className={`${TOUCH_MIN_CLASS} flex w-full items-center justify-between gap-3 border-b border-line px-3 py-2 text-left ${selected ? 'bg-accent-tint' : ''}`}
    >
      <span>
        <span className="flex items-center gap-1 font-semibold">
          {muscleLabel(row.muscle)} {selected && <Icon name="check" className="size-4 shrink-0 text-accent-text" />}
        </span>
        <span className="flex flex-col text-[13px] text-ink-dim">
          <RecoveryStatus state={row.state} />
          <span>{row.hoursSinceLastTrained === null ? 'Not trained yet' : `Last trained ${Math.round(row.hoursSinceLastTrained)} h ago`}</span>
        </span>
      </span>
      <span className="shrink-0 text-right">
        <span className="block font-condensed text-lg font-semibold tabular-nums" title={formatWeight(row.volumeKg7d, unit)}>{formatTonnage(row.volumeKg7d, unit)}</span>
        <span className="block text-[13px] text-ink-dim">{row.hardSets7d} hard {row.hardSets7d === 1 ? 'set' : 'sets'}</span>
      </span>
    </button>
  )
}

export default function RecoveryPage() {
  const state = useRecovery()
  const unit = useWeightUnit()
  const [selected, setSelected] = useState('chest')
  const selectFromMap = (muscle: string) => {
    setSelected(muscle)
    const row = document.getElementById(rowId(muscle))
    // Aligning to the viewport's bottom can leave the focused row under the fixed tab bar.
    row?.scrollIntoView({ block: 'center', inline: 'nearest' })
    row?.focus({ preventScroll: true })
  }
  return (
    <main className="px-5 py-4">
      <Link to="/stats" className={`${TOUCH_MIN_CLASS} inline-flex items-center gap-2 text-sm text-ink-dim`}>
        <Icon name="chevron" className="size-4 rotate-90" /> Stats
      </Link>
      <h1 className="font-condensed text-[31px] leading-tight font-bold">Recovery</h1>
      <p className="mb-3 text-sm text-ink-dim">Tap a region or choose a muscle below.</p>
      {state.status === 'LOADING' ? <Skeleton label="Loading recovery" rows={4} /> : <>
        <RecoveryBodyMap muscles={state.recovery.muscles} selected={selected} onSelect={selectFromMap} />
        <section aria-labelledby="recovery-muscles" aria-describedby="recovery-volume">
          <div className="flex items-center justify-between gap-3">
            <h2 id="recovery-muscles" className="text-lg font-semibold">Muscles</h2>
            <span className="text-xs text-ink-dim">Last 7 days</span>
          </div>
          <p id="recovery-volume" className="mb-2 text-xs text-ink-dim">Assisted sets add 0 {unit} to volume.</p>
          <ul aria-labelledby="recovery-muscles" className="border-t border-line">
            {state.recovery.muscles.map((row) => <li key={row.muscle}>
              <MuscleRow row={row} unit={unit} selected={selected === row.muscle} onSelect={() => setSelected(row.muscle)} />
            </li>)}
          </ul>
        </section>
      </>}
    </main>
  )
}
