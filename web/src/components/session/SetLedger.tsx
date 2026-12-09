import { useWeightUnit } from '../../features/units/UnitProvider'
import { formatWeight, type WeightUnit } from '../../features/units/units'
import { useRef, useState } from 'react'
import type { Observed } from '../../features/equipment/inference'
import type { RackEntry } from '../../features/equipment/model'
import { formatRecordValue } from '../../features/session/recordFormat'
import type { RecordHit } from '../../features/session/records'
import { RECORD_LABELS } from '../../features/stats/metrics'
import { liveSetIndex } from '../../features/session/edit'
import { defaultPerSide } from '../../features/session/kinds'
import { setTypeOf } from '../../features/session/setTypes'
import type { SessionExerciseDraft, SetDraft } from '../../features/session/types'
import { useEffortPreference } from '../../theme/useThemePreference'
import { parseValue } from '../ui/NumericField'
import { TOUCH_MIN_CLASS } from '../ui/touch'
import SetSheet from './SetSheet'
import WeightSheet from './WeightSheet'

type SetLedgerProps = {
  setRecords?: ReadonlyMap<string, RecordHit>
  compact?: boolean
  exercise: SessionExerciseDraft
  equipment?: string | null
  readOnly: boolean
  rack: RackEntry | null
  rackOff?: boolean
  observed: Observed | null
  observedPerHand?: Observed | null
  sessionId: string
  exerciseName: string
  onSetChange: (exerciseId: string, setId: string, patch: Partial<SetDraft>) => void
}

function summary(set: SetDraft, unit: WeightUnit) {
  return [
    set.weightKg == null ? null : formatWeight(set.weightKg, unit),
    set.reps == null ? null : `${set.reps} reps`,
    set.durationSeconds == null ? null : `${set.durationSeconds} s`,
    set.distanceKm == null ? null : `${set.distanceKm} km`,
    set.rpm == null ? null : `${set.rpm} RPM`,
  ].filter((value) => value != null).join(' · ') || '—'
}

function LedgerRow({ exercise, set, live, open, effort, onOpen, onClose, ...props }: SetLedgerProps & {
  set: SetDraft
  live: boolean
  open: boolean
  effort: boolean
  onOpen: () => void
  onClose: () => void
}) {
  const unit = useWeightUnit()
  const [showWeight, setShowWeight] = useState(false)
  const [showSheet, setShowSheet] = useState(false)
  const weightButton = useRef<HTMLButtonElement>(null)
  const tagButton = useRef<HTMLButtonElement>(null)
  const record = set.completed ? props.setRecords?.get(set.id) : null
  const tag = setTypeOf(set.setType)
  const weightLabel = `${exercise.bodyweight ? 'Added weight' : 'Weight'} (${unit})`
  const weightFigure = set.weightKg == null ? 'Add weight' : formatWeight(set.weightKg, unit)
  const change = (patch: Partial<SetDraft>) => props.onSetChange(exercise.id, set.id, patch)
  const field = (label: string, key: 'reps' | 'durationSeconds' | 'distanceKm' | 'rpm' | 'rir' | 'rpe') => (
    <label className="flex min-w-0 flex-col">
      <span className="text-xs font-sans text-ink-dim">{label}</span>
      <input
        type="number" inputMode="decimal" aria-label={label} value={set[key] ?? ''}
        onInput={(event) => change({ [key]: parseValue(event.currentTarget.value) })}
        className={`${TOUCH_MIN_CLASS} w-24 border-b border-line-strong bg-transparent tabular-nums ${live ? 'text-[49px] leading-[56px]' : 'text-xl'}`}
      />
    </label>
  )
  const strength = exercise.kind === 'STRENGTH' || set.reps != null || set.weightKg != null
  const total = defaultPerSide(props.equipment) && !set.perSide
  return (
    <div role="group" aria-label={`Set ${set.setIndex + 1}`}
      className={`border-t border-t-line font-condensed tabular-nums ${live ? props.compact ? 'min-h-14 px-5' : 'min-h-[72px] border-l-4 border-l-accent bg-accent-tint pl-4 pr-3' : 'min-h-12 px-5 text-ink-dim'}`}>
      <div className="flex flex-wrap items-center gap-3 py-1">
        {props.readOnly
          ? <span className="w-5 text-sm text-ink-dim">{tag.glyph == null ? set.setIndex + 1
            : <><span aria-hidden="true">{tag.glyph}</span><span className="sr-only">{tag.word}</span></>}</span>
          : <button ref={tagButton} type="button" aria-label={`Set ${set.setIndex + 1}, ${tag.word}. Change type`}
            onClick={() => setShowSheet(true)}
            className={`${TOUCH_MIN_CLASS} text-sm ${tag.glyph == null ? 'text-ink-dim' : 'font-semibold text-ink'}`}>{tag.glyph ?? set.setIndex + 1}</button>}
        {open && !props.readOnly ? (
          <>
            {strength && <>
              <button ref={weightButton} type="button" aria-label={`${weightLabel}: ${weightFigure}`}
                onClick={() => setShowWeight(true)}
                className={`${TOUCH_MIN_CLASS} text-left ${live ? 'text-[49px] leading-[56px]' : 'text-xl'}`}>{weightFigure}</button>
              {field('Reps', 'reps')}
            </>}
            {(exercise.kind !== 'STRENGTH' || set.durationSeconds != null) && field('Duration (s)', 'durationSeconds')}
            {(exercise.kind === 'CARDIO' || set.distanceKm != null) && field('Distance (km)', 'distanceKm')}
            {(exercise.kind === 'CARDIO' || set.rpm != null) && field('RPM', 'rpm')}
            {effort && set.rpe == null && field('RIR (reps in reserve)', 'rir')}
            {effort && set.rir == null && field('RPE', 'rpe')}
            {!live && <button type="button" onClick={onClose} className={`${TOUCH_MIN_CLASS} text-sm font-sans`}>Close set {set.setIndex + 1}</button>}
          </>
        ) : props.readOnly ? (
          <span className={`flex-1 ${live ? props.compact ? 'text-[31px] leading-9' : 'text-[49px] leading-[56px]' : 'text-xl'}`}><span className="sr-only">{exercise.bodyweight && set.weightKg != null ? `Added weight (${unit}) ` : ''}</span>{summary(set, unit)}</span>
        ) : (
          <button type="button" onClick={onOpen} aria-label={`Edit set ${set.setIndex + 1}: ${summary(set, unit)}`}
            className={`${TOUCH_MIN_CLASS} flex-1 text-left ${live ? 'text-[49px] leading-[56px]' : 'text-xl'}`}>{summary(set, unit)}</button>
        )}
        {set.rir != null && (!open || !effort || props.readOnly) && <span className="text-sm font-sans">RIR {set.rir}</span>}
        {set.rpe != null && (!open || !effort || props.readOnly) && <span className="text-sm font-sans">RPE {set.rpe}</span>}
        {set.completed && <span role="img" aria-label={record ? 'Logged, record' : 'Logged'} className="ml-auto">✓</span>}
      </div>
      {record != null && <span className="ml-8 -mt-0.5 mb-2 inline-flex items-baseline gap-1.5 bg-ink px-2 font-condensed text-sm leading-[26px] font-semibold tracking-[.02em] text-ground">
        <b className="text-xs font-bold uppercase tracking-[.08em]">Record</b>{RECORD_LABELS[record.type]} {formatRecordValue(record, unit)} · new best
      </span>}
      {showSheet && !props.readOnly && <SetSheet set={set} equipment={props.equipment} returnFocus={tagButton} onChange={change} onClose={() => setShowSheet(false)}
        caption={`${props.exerciseName} · ${summary(set, unit)} · ${set.completed ? 'logged' : 'not logged yet'}`} />}
      {showWeight && open && !props.readOnly && <WeightSheet
        exerciseName={props.exerciseName} setNumber={set.setIndex + 1} label={weightLabel}
        value={set.weightKg ?? null} kind={exercise.kind} bodyweight={exercise.bodyweight}
        rack={props.rack} rackOff={props.rackOff} observed={props.observedPerHand ?? props.observed}
        sessionId={props.sessionId} returnFocus={weightButton} hands={total ? 2 : 1}
        onChange={(weightKg) => change({ weightKg })} onClose={() => setShowWeight(false)}
      />}
    </div>
  )
}

export default function SetLedger(props: SetLedgerProps) {
  const [openId, setOpenId] = useState<string | null>(null)
  const { enabled } = useEffortPreference()
  const live = liveSetIndex(props.exercise)
  const selected = props.exercise.sets.find((set) => set.id === openId)?.id ?? (live == null ? null : props.exercise.sets[live]!.id)
  return <div className="mt-3 border-b border-line">
    {props.exercise.sets.map((set, index) => <LedgerRow key={set.id} {...props} set={set}
      live={index === live} open={set.id === selected} effort={enabled}
      onOpen={() => setOpenId(set.id)} onClose={() => setOpenId(null)} />)}
  </div>
}
