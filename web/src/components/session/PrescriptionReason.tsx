import { useWeightUnit } from '../../features/units/UnitProvider'
import { formatWeight, toDisplay } from '../../features/units/units'
import { useState } from 'react'
import { Link } from 'react-router'
import { formatReason, formatStepSource } from '../../features/progression/reason'
import type { PrescriptionReasonResult } from '../../features/progression/usePrescriptionReason'
import { formatDuration } from '../../features/stats/format'

export default function PrescriptionReason({
  result,
  placeId,
}: {
  result: PrescriptionReasonResult
  placeId: string | null
}) {
  const unit = useWeightUnit()
  const [expanded, setExpanded] = useState(false)
  if (result.status === 'UNAVAILABLE' || result.status === 'LOADING') return null
  if (result.status === 'DRIFT') {
    const storedParts: string[] = []
    const nextParts: string[] = []
    // Only the targets the rule prescribes can drift; a timed entry keeps the routine's reps.
    const timed = result.prescription.rule === 'TIME'

    if (!timed && result.storedWeightKg !== result.prescription.weightKg) {
      storedParts.push(result.storedWeightKg == null ? 'no load' : formatWeight(result.storedWeightKg, unit))
      nextParts.push(result.prescription.weightKg == null ? 'no load' : formatWeight(result.prescription.weightKg, unit))
    }

    if (!timed && result.storedReps !== result.prescription.reps) {
      storedParts.push(result.storedReps == null ? 'no reps' : `${result.storedReps} reps`)
      nextParts.push(result.prescription.reps == null ? 'no reps' : `${result.prescription.reps} reps`)
    }

    if (timed && result.storedDurationSeconds !== result.prescription.durationSeconds) {
      storedParts.push(
        result.storedDurationSeconds == null ? 'no duration' : formatDuration(result.storedDurationSeconds),
      )
      nextParts.push(
        result.prescription.durationSeconds == null
          ? 'no duration'
          : formatDuration(result.prescription.durationSeconds),
      )
    }

    const oldText = storedParts.join(', ')
    const nextText = nextParts.join(', ')
    return (
      <p role="status" className="text-xs text-warn">
        Prescribed {oldText} when this session was opened. History, the routine, the place's equipment or your display unit has changed since; today it would be {nextText}.
      </p>
    )
  }
  const { reason, evidence } = result.prescription
  return (
    <div className="text-xs text-ink-dim">
      <span>{formatReason(reason, unit)}</span>{' '}
      <button type="button" aria-expanded={expanded} onClick={() => setExpanded(!expanded)}>
        why
      </button>
      {expanded && evidence != null && (
        <div>
          {result.prescription.rule === 'TIME' ? (
            <p>{evidence.countedSets.map((s) => s.durationSeconds ?? '—').join(' ') + ' s'}</p>
          ) : result.prescription.rule === 'PYRAMID' ? (
            <p>{evidence.countedSets.map((set) => {
              const load = set.weightKg == null ? '—' : toDisplay(set.weightKg, unit)
              return `${set.reps ?? '—'} @ ${load}`
            }).join(' · ') + ` ${unit}`}</p>
          ) : (
            <p>
              {evidence.countedSets.map((set) => set.reps ?? '—').join(' ')} @{' '}
              {evidence.countedSets[0]?.weightKg == null ? `— ${unit}` : formatWeight(evidence.countedSets[0].weightKg, unit)}
            </p>
          )}
          {evidence.stepSource != null && <p>{formatStepSource(evidence.stepSource)}</p>}
          {evidence.stepSource?.tier === 'DEFAULT' && placeId != null && (
            <Link to={`/settings/places/${placeId}/equipment`}>Describe your rack</Link>
          )}
          {evidence.missStreak > 0 && <p>{evidence.missStreak} of 3 misses before a deload</p>}
        </div>
      )}
    </div>
  )
}
