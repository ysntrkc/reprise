import type { WeightUnit } from '../../features/equipment/model'
import { isPlateMass, labelInkFor } from '../../theme/plates'
import { PRESETS } from '../../theme/presets'
import { useThemePreference } from '../../theme/useThemePreference'

interface PlateChipProps {
  /** Plate mass in the equipment's own `unit`, never converted. A non-standard kg mass shows as chrome. */
  readonly mass: number
  /** The equipment's unit (not the account's). Pound plates have no colour standard here: neutral, printed. */
  readonly unit?: WeightUnit
  readonly count?: number
  readonly selected?: boolean
  /** Forces the neutral chrome look: dumbbells and weight stacks have no colour standard. */
  readonly chrome?: boolean
  readonly className?: string
}

/** One weight plate, coloured by mass from the active preset's scale (Okabe remaps it itself). */
export default function PlateChip({ mass, unit = 'kg', count, selected = false, chrome = false, className = '' }: PlateChipProps) {
  const { presetId } = useThemePreference()
  const scale = PRESETS[presetId].plates
  const key = String(mass)
  const neutral = unit === 'lb'
  const fill = !chrome && isPlateMass(key) ? scale[key] : scale['1.25']
  return (
    <span
      style={neutral ? undefined : { backgroundColor: fill, color: labelInkFor(fill) }}
      className={`${neutral ? 'border border-line-strong bg-raise text-ink ' : ''}inline-flex min-w-10 items-center justify-center gap-1 rounded-plate px-2 py-1 font-condensed text-base font-semibold tabular-nums ${
        selected ? 'ring-2 ring-accent' : ''
      } ${className}`}
    >
      {mass}
      {count !== undefined && <span className="font-bold">{`×${count}`}</span>}
    </span>
  )
}
