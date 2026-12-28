import Icon from '../../components/ui/Icon'
import { formatIsoDay } from '../stats/dates'
import { formatEstimate, formatEstimateRange } from '../stats/format'
import { useWeightUnit } from '../units/UnitProvider'
import type { StrengthAfterBreak } from './retention'

const TITLE_ID = 'strength-after-break'
const LABEL_CLASS = 'font-condensed text-xs font-semibold uppercase tracking-widest text-ink-dim'
const FIGURE_CLASS = 'font-condensed text-[39px] font-bold leading-[42px]'

function Note() {
  return (
    <p className="mt-1 flex items-start gap-1.5 text-[13px] text-ink-dim">
      <Icon name="info" className="mt-px size-4 shrink-0" />
      <span>This doesn&apos;t change your suggested weights.</span>
    </p>
  )
}

/** F-23: how much of this exercise's recent strength is likely left. Renders nothing under three weeks. */
export default function StrengthAfterBreakCard({ estimate }: { readonly estimate: StrengthAfterBreak }) {
  const weightUnit = useWeightUnit()
  if (estimate.kind === 'NONE') return null
  return (
    <section aria-labelledby={TITLE_ID} className="mb-4 border border-line bg-surface px-3 py-3">
      <h2 id={TITLE_ID} className={`flex items-center gap-1.5 ${LABEL_CLASS}`}>
        <Icon name="clock" className="size-4" />After time off
      </h2>
      <p className="mt-1 text-base font-semibold">
        Last trained {formatIsoDay(estimate.lastTrained)} · {estimate.daysOff} days ago
      </p>
      {estimate.kind === 'RANGE' ? (
        <>
          <p className={`mt-2 ${LABEL_CLASS}`}>Likely e1RM today</p>
          <p className={FIGURE_CLASS}>{formatEstimateRange(estimate.lowKg, estimate.highKg, weightUnit)}</p>
          <p className="text-[13px] text-ink-dim">
            {estimate.lowPercent}–{estimate.highPercent} % of your recent best,{' '}
            {formatEstimate(estimate.recentBestKg, weightUnit)} on {formatIsoDay(estimate.recentBestOn)}
          </p>
          <p className="mt-2 border-t border-line pt-2 text-[15px]">Strength usually holds for about three weeks, then eases off.</p>
        </>
      ) : (
        <>
          <p className={`mt-1 ${FIGURE_CLASS}`}>Long break</p>
          <p className="mt-2 border-t border-line pt-2 text-[15px]">
            After more than six months there is no reliable estimate. Start light, build up over a few sessions, then test
            a heavy set again.
          </p>
        </>
      )}
      <Note />
    </section>
  )
}
