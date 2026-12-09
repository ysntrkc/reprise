import { useWeightUnit } from '../../features/units/UnitProvider'
import { LB_PER_KG, formatWeight, toDisplay } from '../../features/units/units'
import { formatTimerDuration } from '../../features/stats/format'
import { unitOf, type RackEntry } from '../../features/equipment/model'
import { baseOf, formatIn, perEndPlates, rackFigure, kgToUnit } from '../../features/equipment/ladder'
import type { LoggingKind } from '../../features/session/types'
import { DEFAULT_BAR_KG, DEFAULT_PLATES, DEFAULT_PLATES_LB, platesPerSide, unlimited } from '../../lib/plates'
import PlateChip from '../ui/PlateChip'

type LoadVisualProps = {
  equipment: string | null
  weightKg: number | null
  perSide: boolean
  bodyweight: boolean
  kind: LoggingKind
  rack: RackEntry | null
  /** Two same-kind entries at this place: no bar or plate drawing from a guessed rack. */
  rackOff?: boolean
  elapsedSeconds?: number
}

export default function LoadVisual({ equipment, weightKg, perSide, bodyweight, kind, rack, rackOff = false, elapsedSeconds = 0 }: LoadVisualProps) {
  const unit = useWeightUnit()
  if (kind === 'HOLD') return <p className="font-condensed text-6xl tabular-nums">{formatTimerDuration(elapsedSeconds)}</p>
  if (weightKg == null) return <p className="font-condensed text-6xl">—</p>
  const figure = formatWeight(weightKg, unit, { signed: bodyweight })
  // The rack's own figure beside the account total, only when a described rack is in another unit.
  const rackTotal = rackFigure(weightKg, rack, unit)
  const big = (
    <>
      <p className="font-condensed text-6xl tabular-nums">{figure}</p>
      {rackTotal != null && <p className="text-sm text-ink-dim tabular-nums">{rackTotal}</p>}
    </>
  )

  if (equipment === 'body only' || equipment === 'bodyweight') {
    return <p className="font-condensed text-3xl">{weightKg > 0 ? `${formatWeight(weightKg, unit, { signed: true })} · added to bodyweight` : 'Bodyweight'}</p>
  }
  if (rackOff && (equipment === 'barbell' || equipment === 'e-z curl bar')) {
    return <p className="font-condensed text-6xl tabular-nums">{figure}</p>
  }
  if (equipment === 'barbell' || equipment === 'e-z curl bar') {
    // A BARBELL rack describes the Olympic bar: its base is that bar, never an EZ bar's. An EZ curl
    // keeps the 10 kg assumption and borrows a kg rack's plates; a pound rack's plates would need a
    // pound EZ-bar weight nobody has described, so it falls back to the standard kg tray.
    const ez = equipment === 'e-z curl bar'
    const barRack = rack?.kind === 'BARBELL' && !(ez && unitOf(rack) === 'lb') ? rack : null
    const rackUnit = barRack != null ? unitOf(barRack) : 'kg'
    // ponytail: EZ bars vary from 7–12 kg; replace the 10 kg assumption when EZ_BAR rack support lands.
    const bar = ez ? 10 : barRack != null && baseOf(barRack) > 0 ? baseOf(barRack) : rackUnit === 'lb' ? 45 : DEFAULT_BAR_KG
    const available = barRack != null && barRack.plates.length > 0 ? perEndPlates(barRack)
      : unlimited(rackUnit === 'lb' ? DEFAULT_PLATES_LB : DEFAULT_PLATES)
    const { perSide: plates, remainderKg: remainder } = platesPerSide(kgToUnit(weightKg, rackUnit), bar, available)
    const plateKg = (mass: number): number => (rackUnit === 'lb' ? mass / LB_PER_KG : mass)
    return (
      <figure className="grid gap-2">
        {big}
        <div aria-hidden="true" className="flex min-h-24 items-center justify-center gap-1 overflow-hidden">
          <span className="h-2 min-w-12 flex-1 bg-ink-dim" />
          <span className="h-8 w-2 shrink-0 bg-ink-dim" />
          {plates.map((mass, index) => (
            <span key={index} style={{ height: Math.min(92, 30 + plateKg(mass) * 3), width: Math.min(22, 10 + plateKg(mass) * 0.5), writingMode: 'vertical-rl' }} className="shrink-0">
              <PlateChip mass={mass} unit={rackUnit} className="h-full w-full min-w-0! rotate-180 px-0! text-xs" />
            </span>
          ))}
          <span className="h-2.5 min-w-12 flex-1 bg-ink-dim" />
        </div>
        <figcaption className="text-sm text-ink-dim">{`${formatIn(bar, rackUnit)} bar · per side ${plates.length > 0 ? plates.join(' · ') : 'none'}`}</figcaption>
        {remainder > 0 && <p className="text-sm text-warn">{formatIn(remainder, rackUnit)} short of the logged load.</p>}
        {remainder < 0 && <p className="text-sm text-warn">The bar alone is heavier than the logged load.</p>}
      </figure>
    )
  }
  if (equipment === 'dumbbell') {
    const handKg = perSide ? weightKg : weightKg / 2
    const hand = formatWeight(handKg, unit)
    const caption = perSide
      ? `${hand} · each hand · ${formatWeight(weightKg * 2, unit)} total`
      : `${formatWeight(weightKg, unit)} total · ${hand} each hand`
    return (
      <figure className="grid gap-2">
        {big}
        <div aria-hidden="true" className="flex justify-center gap-8">
          {[0, 1].map((index) => (
            <span key={index} className="flex items-center">
              <span className="h-16 w-6 bg-ink-dim" />
              <span className="grid h-5 min-w-12 place-items-center bg-ink-dim px-1 font-condensed text-sm font-bold tabular-nums text-ground">{toDisplay(handKg, unit)}</span>
              <span className="h-16 w-6 bg-ink-dim" />
            </span>
          ))}
        </div>
        <figcaption className="text-sm text-ink-dim">{caption}</figcaption>
      </figure>
    )
  }
  if (equipment === 'machine' || equipment === 'cable') {
    // ponytail: stacks are illustrative 5 kg plates; replace when described stack rack kinds land.
    const count = Math.max(12, Math.ceil(weightKg / 5) + 2)
    const pin = Math.round(weightKg / 5)
    return (
      <figure className="grid gap-2">
        {big}
        <div aria-hidden="true" className="mx-auto grid w-24 gap-1">
          {Array.from({ length: count }, (_value, index) => <span key={index} className="h-2 bg-ink-dim">{index + 1 === pin && <span className="ml-3 block h-2 w-3 border border-ink bg-surface" />}</span>)}
        </div>
        <figcaption className="text-sm text-ink-dim">{`pin at plate ${pin} of ${count} · ${formatWeight(5, unit)} plates`}</figcaption>
      </figure>
    )
  }
  return <p className="font-condensed text-6xl tabular-nums">{figure}</p>
}
