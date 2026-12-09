import { QueryClientContext } from '@tanstack/react-query'
import { useContext } from 'react'
import { formatTimerDuration } from '../../features/stats/format'
import { api } from '../../api/instance'
import { useOnline } from '../../api/online'
import { updateWeightUnit } from '../../features/units/api'
import { useWeightUnit } from '../../features/units/UnitProvider'
import type { WeightUnit } from '../../features/units/units'
import { useState } from 'react'
import { readRestDefaults, readRestSound, setRestDefault, writeRestSound, type RestDefaults } from '../../theme/preferences'
import { TOUCH_MIN_CLASS } from '../ui/touch'
import { useEffortPreference } from '../../theme/useThemePreference'

/**
 * The effort-tracking switch.
 *
 * `role="switch"` rather than a checkbox: this turns a behaviour on and off immediately, it does
 * not select a value to be submitted later.
 */
export default function LoggingSection() {
  const queryClient = useContext(QueryClientContext)
  const { enabled, setEnabled } = useEffortPreference()
  const unit = useWeightUnit()
  const online = useOnline()
  const [savingUnit, setSavingUnit] = useState(false)
  const [unitError, setUnitError] = useState<string | null>(null)
  const chooseUnit = async (next: WeightUnit) => {
    setSavingUnit(true)
    setUnitError(null)
    try { await updateWeightUnit(api, next, queryClient) }
    catch (cause) { setUnitError(cause instanceof Error ? cause.message : 'Could not change units') }
    finally { setSavingUnit(false) }
  }
  const [rest, setRest] = useState(readRestDefaults)
  const chooseRest = (kind: keyof RestDefaults, raw: string) => {
    const seconds = raw === 'off' ? null : Number(raw)
    setRestDefault(kind, seconds)
    setRest((previous) => ({ ...previous, [kind]: seconds }))
  }
  const [sound, setSound] = useState(readRestSound)
  const chooseSound = (on: boolean) => { writeRestSound(on); setSound(on) }

  return (
    <section className="mb-6">
      <h2 className="px-5 pb-2 font-condensed text-[13px] font-semibold uppercase tracking-widest text-ink-dim">Logging</h2>
      <label className="flex min-h-14 items-center justify-between gap-3 border-y border-line bg-surface px-5 py-2 text-base text-ink">
        <span>Weights in</span>
        <select value={unit} disabled={!online || savingUnit} onChange={(event) => void chooseUnit(event.target.value as WeightUnit)}
          className={`${TOUCH_MIN_CLASS} rounded-control border border-line-strong bg-surface px-2`}>
          <option value="kg">Kilograms</option><option value="lb">Pounds</option>
        </select>
      </label>
      {!online && <p className="px-5 text-xs text-ink-dim">Needs a connection</p>}
      {unitError != null && <p role="alert" className="px-5 text-xs text-warn">{unitError}</p>}
      <label className={`flex items-center gap-3 bg-surface px-5 pt-3 ${TOUCH_MIN_CLASS}`}>
        <input
          type="checkbox"
          role="switch"
          className="size-[22px] accent-accent"
          checked={enabled}
          onChange={(event) => setEnabled(event.target.checked)}
        />
        <span className="flex-1 text-base text-ink">Ask for effort on every set</span>
      </label>
      {/*
        The switch governs whether you are *asked*, never whether stored data is shown — so the
        copy has to say the second part out loud, or it reads as "hide my history". RIR and RPE
        are initialisms and stay uppercase: set lowercase at this size they read as typos.
      */}
      <p className="bg-surface px-5 pb-3 text-[13px] text-ink-dim">
        Adds RIR and RPE boxes to the set row. Values already recorded stay visible whether this is
        on or off.
      </p>
      {(['betweenSets', 'betweenExercises'] as const).map((kind) => (
        <label key={kind} className="flex min-h-14 items-center justify-between gap-3 border-b border-line bg-surface px-5 py-2 text-base text-ink">
          <span>{kind === 'betweenSets' ? 'Rest between sets' : 'Rest between exercises'}</span>
          <select
            value={rest[kind] ?? 'off'}
            onChange={(event) => chooseRest(kind, event.target.value)}
            className={`${TOUCH_MIN_CLASS} rounded-control border border-line-strong bg-surface px-2`}
          >
            <option value="off">Off</option>
            {Array.from({ length: 19 }, (_value, index) => 30 + index * 15).map((seconds) => (
              <option key={seconds} value={seconds}>{formatTimerDuration(seconds)}</option>
            ))}
          </select>
        </label>
      ))}
      <label className={`flex items-center gap-3 bg-surface px-5 pt-3 ${TOUCH_MIN_CLASS}`}>
        <input
          type="checkbox"
          role="switch"
          className="size-[22px] accent-accent"
          checked={sound}
          onChange={(event) => chooseSound(event.target.checked)}
        />
        <span className="flex-1 text-base text-ink">Sound at end of rest</span>
      </label>
      <p className="border-b border-line bg-surface px-5 pb-3 text-[13px] text-ink-dim">
        A short tone at 0:00. iPhone plays it only while Reprise is open; a locked phone stays silent.
      </p>
    </section>
  )
}
