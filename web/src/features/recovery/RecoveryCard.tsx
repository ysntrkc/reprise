import { Link } from 'react-router'
import Icon from '../../components/ui/Icon'
import { TOUCH_MIN_CLASS } from '../../components/ui/touch'
import { muscleLabel } from '../balance/muscles'
import type { Recovery } from './recovery'

export default function RecoveryCard({ recovery }: { recovery: Recovery }) {
  const { muscles, suggestions } = recovery
  const recovered = [...new Set([
    ...suggestions,
    ...muscles.filter((row) => row.state === 'RECOVERED').map((row) => row.muscle),
  ])].slice(0, 4)
  const neglected = suggestions.filter((muscle) => muscles.some((row) => row.muscle === muscle && row.notTrainedLately))
  const recovering = muscles.filter((row) => row.state !== 'RECOVERED')
  return (
    <section aria-labelledby="today-recovery" className="mx-5 mt-4 border border-line bg-surface px-3 pt-3">
      <h2 id="today-recovery" className="mb-1 text-lg font-semibold">Recovery</h2>
      <p id="today-recovered" className="font-condensed text-xs uppercase tracking-widest text-ink-dim">Recovered</p>
      {recovered.length > 0 ? (
        <ul aria-labelledby="today-recovered" className="mt-1 flex flex-wrap gap-1 text-[13px]">
          {recovered.map((muscle) => <li key={muscle} className="border border-line-strong px-1.5 py-0.5">{muscleLabel(muscle)}</li>)}
        </ul>
      ) : <p className="text-sm text-ink-dim">None yet</p>}
      <div className="mt-2 border-t border-line pt-2 text-sm">
        <p><strong>Train today:</strong> {suggestions.length > 0 ? suggestions.map(muscleLabel).join(', ') : 'No recovered muscles to suggest'}</p>
        {neglected.length > 0 && <p className="text-[13px] text-ink-dim">{neglected.map(muscleLabel).join(', ')}: not trained lately</p>}
      </div>
      {recovering.length > 0 && <p className="mt-1 text-[13px] text-ink-dim">
        Still recovering: {recovering.slice(0, 2).map((row) => muscleLabel(row.muscle)).join(', ')}{recovering.length > 2 ? ` +${recovering.length - 2} more` : ''}
      </p>}
      <Link to="/stats/recovery" className={`${TOUCH_MIN_CLASS} inline-flex items-center gap-2 text-sm font-semibold`}>
        <span className="underline">Recovery map</span><Icon name="chevron" className="size-4 -rotate-90" />
      </Link>
    </section>
  )
}
