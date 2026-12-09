import { TOUCH_MIN_CLASS } from '../ui/touch'
type SupersetLinkProps = {
  /** Gap `gap` sits between entries `gap` and `gap + 1`. `n` entries have `n - 1` gaps. */
  gap: number
  linked: boolean
  onToggle: (gap: number) => void
}

/**
 * The affordance for one gap between two adjacent entries.
 *
 * It sits between the two rows rather than inside either, because that is where the relationship
 * lives: a superset is a property of a pair, and a control inside one row can only ever state it
 * from one side. Deliberately the whole grouping UI — no group container, no group header. A
 * container would need a drag model the editor does not have, and would put a second, competing
 * notion of position on a screen whose ordering the list already expresses.
 */
export default function SupersetLink({ gap, linked, onToggle }: SupersetLinkProps) {
  return (
    <li className="flex items-center justify-center py-1">
      <button
        type="button"
        onClick={() => onToggle(gap)}
        aria-label={linked ? 'Break this superset' : 'Superset with next exercise'}
        aria-pressed={linked}
        className={
          linked
            ? `${TOUCH_MIN_CLASS} px-3 text-xs font-medium text-ink`
            : `${TOUCH_MIN_CLASS} px-3 text-xs text-ink-dim`
        }
      >
        {linked ? 'Superset · split' : 'Link as superset'}
      </button>
    </li>
  )
}
