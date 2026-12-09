import { useState } from 'react'
import { LB_PER_KG } from '../../features/units/units'
import { baseOf, formatIn, kgToUnit, perEndPlates, storableLoadKg, toSub } from '../../features/equipment/ladder'
import { inSessionDomain } from '../../features/equipment/storable'
import { SESSION_WEIGHT_LIMIT_KG } from '../../features/session/validate'
import { unitOf, type RackEntry, type WeightUnit } from '../../features/equipment/model'
import { BAR_OPTIONS, BAR_OPTIONS_LB, DEFAULT_BAR_KG, DEFAULT_PLATES, DEFAULT_PLATES_LB, platesPerSide, unlimited } from '../../lib/plates'
import { isPlateMass, labelInkFor } from '../../theme/plates'
import { PRESETS } from '../../theme/presets'
import type { PlateScale } from '../../theme/types'
import { useThemePreference } from '../../theme/useThemePreference'
import PlateChip from '../ui/PlateChip'
import { TOUCH_MIN_CLASS } from '../ui/touch'

type PlateCalculatorProps = {
  targetKg: number
  rack: RackEntry | null
  onPick: (targetKg: number) => void
  onClose?: () => void
  readOnly?: boolean
}

/** Non-standard microplates use neutral chrome instead of a missing theme colour. */
function fillFor(size: number, scale: PlateScale): string {
  const key = String(size)
  return isPlateMass(key) ? scale[key] : scale['1.25']
}

type PlateStyle = { className: string; style?: { backgroundColor: string; color: string } }

/** Pound plates have no colour standard here: raised grey with the printed label, like `PlateChip`. */
function plateStyleFor(size: number, scale: PlateScale, unit: WeightUnit): PlateStyle {
  if (unit === 'lb') return { className: 'border border-line-strong bg-raise text-ink' }
  const fill = fillFor(size, scale)
  return { className: '', style: { backgroundColor: fill, color: labelInkFor(fill) } }
}

/**
 * Everything here is in the RACK's unit (kg for the fallback and legacy racks, its own for a native
 * one), never the account's: the bar and plates are hardware. The tray is bounded by the per-end
 * inventory, never the stored total-across-both-handles counts. Only a rack that never described
 * plates falls back to the unlimited standard tray of its unit. A single implement with a positive
 * base fixes the bar; otherwise the bar selector stays. Add/strip a pair in integer sub-units of
 * the rack unit from the displayed plates, then store the COMPLETE load once with `storableLoadKg`.
 * `readOnly` freezes edits; the optional Close affordance remains navigation only.
 */
export default function PlateCalculator({ targetKg, rack, onPick, onClose, readOnly = false }: PlateCalculatorProps) {
  const unit: WeightUnit = rack != null ? unitOf(rack) : 'kg'
  const [selectedBar, setSelectedBar] = useState(DEFAULT_BAR_KG)
  const { presetId } = useThemePreference()
  const plateScale = PRESETS[presetId].plates
  const barFromRack = rack != null && rack.implementCount === 1 && baseOf(rack) > 0 ? baseOf(rack) : null
  const barOptions = unit === 'lb' ? BAR_OPTIONS_LB : BAR_OPTIONS
  // The choice is kept per unit: a kg bar chosen earlier is not a pound option, so it falls back.
  const bar = barFromRack ?? (barOptions.includes(selectedBar) ? selectedBar : barOptions[0]!)

  // `rack.plates.length === 0` — not "the per-end inventory came back empty" — is the fallback
  // trigger: a rack that described plates which floor to zero per end has told us the truth, and
  // the truth is an empty tray, not the standard one.
  const standard = unit === 'lb' ? DEFAULT_PLATES_LB : DEFAULT_PLATES
  const available = rack != null && rack.plates.length > 0 ? perEndPlates(rack) : unlimited(standard)
  const trayPlates = [...available].sort((a, b) => b.sizeKg - a.sizeKg)
  const { perSide, remainderKg: remainder } = platesPerSide(kgToUnit(targetKg, unit), bar, available)

  // Built from the plates shown, never from `targetKg`: that is already a rounded load, and
  // stepping from it would compound the rounding on every tap.
  const shownPerSideSub = perSide.reduce((sum, plate) => sum + toSub(plate, unit), 0)
  const loadFor = (deltaPerSideSub: number): number =>
    storableLoadKg(toSub(bar, unit) + 2 * (shownPerSideSub + deltaPerSideSub), unit)
  const plateKg = (size: number): number => (unit === 'lb' ? size / LB_PER_KG : size)
  const subUnits = unit === 'lb' ? 100 : 1000
  const remainingFor = (plate: { sizeKg: number; count: number }): number => {
    const used = perSide.filter((loaded) => loaded === plate.sizeKg).length
    return plate.count - used
  }
  // A pair that would write a total numeric(6,2) cannot store is refused here, in text; the rack keeps the plate.
  const overLimit = (plate: { sizeKg: number; count: number }): boolean =>
    remainingFor(plate) > 0 && !inSessionDomain(loadFor(toSub(plate.sizeKg, unit)))
  const anyOverLimit = trayPlates.some(overLimit)

  return (
    <section className="mt-4 grid gap-3 border-t border-line pt-4">
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <h3 className="text-xs font-semibold uppercase tracking-wide text-ink-dim">Load the bar · {formatIn(bar, unit)} bar</h3>
        <span className="font-condensed text-3xl font-bold tabular-nums">{formatIn(shownPerSideSub / subUnits, unit)} per side</span>
        {onClose && <button type="button" onClick={onClose} className={`${TOUCH_MIN_CLASS} px-3 text-sm underline`}>Close</button>}
      </div>

      {barFromRack == null && (
        <label className="flex items-center gap-2 text-sm">
          <span>Bar</span>
          <select
            aria-label="Bar"
            value={bar}
            disabled={readOnly}
            onChange={(event) => setSelectedBar(Number(event.target.value))}
            className={`${TOUCH_MIN_CLASS} rounded-control border border-line-strong bg-surface px-2`}
          >
            {barOptions.map((option) => <option key={option} value={option}>{formatIn(option, unit)}</option>)}
          </select>
        </label>
      )}
      {perSide.length === 0 && remainder === 0 && <p className="text-sm">Just the bar.</p>}

      <div aria-label="One side of the bar" className="flex h-28 items-center overflow-x-auto border border-line bg-ground px-3">
        <div aria-hidden="true" className="h-2 w-11 shrink-0 bg-ink-dim" />
        <div aria-hidden="true" className="h-6 w-2 shrink-0 bg-ink-dim" />
        {perSide.map((plate, index) => {
          const { className, style } = plateStyleFor(plate, plateScale, unit)
          return (
            <button
              key={index}
              type="button"
              aria-label={`Strip a ${plate} ${unit} plate`}
              disabled={readOnly}
              onClick={() => onPick(loadFor(-toSub(plate, unit)))}
              className={`${TOUCH_MIN_CLASS} flex shrink-0 items-center justify-center disabled:opacity-50`}
            >
              <span
                style={{ ...style, height: Math.min(92, 30 + plateKg(plate) * 3), width: Math.min(22, 10 + plateKg(plate) * 0.5), writingMode: 'vertical-rl' }}
                className={`flex rotate-180 items-center justify-center rounded-plate font-condensed text-xs font-semibold ${className}`}
              >{plate}</span>
            </button>
          )
        })}
        <div aria-hidden="true" className="h-2.5 min-w-3 flex-1 bg-ink-dim" />
      </div>

      <p className="text-xs text-ink-dim">Tap a plate to add it to the bar. Tap a loaded plate to strip it.</p>
      <ul className="flex flex-wrap gap-2 text-sm">
        {trayPlates.map((plate) => {
          const remaining = remainingFor(plate)
          // An unlimited tray has no count to announce or print.
          const left = Number.isFinite(remaining) ? `${remaining} left` : null
          return (
            <li key={plate.sizeKg}>
              <button
                type="button"
                aria-label={`Add a pair of ${plate.sizeKg} ${unit} plates${left == null ? '' : `, ${left}`}`}
                disabled={readOnly || remaining <= 0 || overLimit(plate)}
                aria-describedby={overLimit(plate) ? 'plate-limit-note' : undefined}
                onClick={() => onPick(loadFor(toSub(plate.sizeKg, unit)))}
                className={`${TOUCH_MIN_CLASS} grid min-w-13 justify-items-center rounded-plate px-1.5 py-1 disabled:opacity-35`}
              >
                <PlateChip mass={plate.sizeKg} unit={unit} />
                {left != null && <small className="text-xs text-ink-dim">{left}</small>}
              </button>
            </li>
          )
        })}
      </ul>

      {/* Never rounded away: a calculator that silently answers 60 for a target of 61 has the
          user load something other than what the screen says. */}
      {remainder > 0 && <p className="text-sm text-warn">{formatIn(remainder, unit)} short. No plate here makes it up, so the bar holds {formatIn(bar + (2 * shownPerSideSub) / subUnits, unit)}.</p>}
      {anyOverLimit && <p id="plate-limit-note" role="status" className="text-sm text-warn">A pair that would put the bar over the {SESSION_WEIGHT_LIMIT_KG} kg session limit is disabled.</p>}
      {remainder < 0 && <p className="text-sm text-warn">The bar alone is heavier than this.</p>}
    </section>
  )
}
