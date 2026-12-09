import { useRef, useState } from 'react'
import { useLiveQuery } from 'dexie-react-hooks'
import { db } from '../../db/schema'
import { tier } from '../../features/progression/step'
import { warmupRungs } from '../../features/session/warmups'
import { addWarmups, nextSet } from '../../features/session/edit'
import { defaultPerSide } from '../../features/session/kinds'
import { baseOf, storableKgIn } from '../../features/equipment/ladder'
import { unitOf } from '../../features/equipment/model'
import { fromDisplay } from '../../features/units/units'
import WarmupSheet from './WarmupSheet'
import { useWeightUnit } from '../../features/units/UnitProvider'
import { formatWeight } from '../../features/units/units'
import { setLabel, type LastTime } from '../../features/exercise/usage'
import { Link } from 'react-router'
import type { MirroredRow } from '../../db/schema'
import type { ExerciseKey } from '../../features/equipment/inference'
import { pairName } from '../../features/equipment/kinds'
import { useRack } from '../../features/equipment/useRack'
import { usePrescriptionReason } from '../../features/progression/usePrescriptionReason'
import type { ExercisePatch, SessionExerciseDraft, SetDraft } from '../../features/session/types'
import { formatDuration } from '../../features/stats/format'
import { formatDayMonth } from '../../features/stats/dates'
import { entryFigure } from '../../features/routine/perSet'
import { uuidv7 } from '../../lib/uuidv7'
import type { RecordHit } from '../../features/session/records'
import { formatReminderNote, type Reminder } from '../../features/symptom/reminder'
import Icon from '../ui/Icon'
import { readRestDefaults } from '../../theme/preferences'
import { TOUCH_MIN_CLASS } from '../ui/touch'
import PrescriptionReason from './PrescriptionReason'
import SetLedger from './SetLedger'
import LoadVisual from './LoadVisual'

type FocusExerciseProps = {
  exercise: SessionExerciseDraft
  session: MirroredRow
  readOnly: boolean
  sessionId: string
  placeId: string
  placeName?: string | null
  onSetChange: (exerciseId: string, setId: string, patch: Partial<SetDraft>) => void
  onExerciseChange: (exerciseId: string, patch: ExercisePatch) => void
  name: string | null | undefined
  reminder: Reminder | null
  setRecords?: ReadonlyMap<string, RecordHit>
  lastTime?: LastTime | null
  equipment?: string | null
  elapsedSeconds?: number
  superset?: string | null
  onDetail: (button: HTMLButtonElement) => void
  onSwap: (button: HTMLButtonElement) => void
}

function prescription(exercise: SessionExerciseDraft): string | null {
  const timed = exercise.kind !== 'STRENGTH' && exercise.targetDurationSeconds != null
  if (exercise.targetSets == null && exercise.targetReps == null && exercise.targetSetReps == null && !timed && exercise.targetWeightKg == null) return null
  const sets = exercise.targetSets ?? '—'
  const each = timed ? formatDuration(exercise.targetDurationSeconds!) : exercise.targetReps ?? '—'
  const repsAndTime = exercise.targetSetReps != null
    ? entryFigure({ targetSetReps: exercise.targetSetReps })
    : timed && exercise.targetReps != null
      ? `${sets} × ${exercise.targetReps} · ${formatDuration(exercise.targetDurationSeconds!)}`
      : `${sets} × ${each}`
  const rest = exercise.targetRestSeconds ?? exercise.sets.find((set) => !set.completed)?.restSeconds ?? exercise.sets[0]?.restSeconds ?? readRestDefaults().betweenSets
  return `${repsAndTime}${rest == null ? '' : ` · rest ${formatDuration(rest)}`}${exercise.supersetGroup == null ? '' : ' after the pair'}`
}

export default function FocusExercise({
  exercise, session, readOnly, sessionId, placeId, placeName = null, onSetChange, onExerciseChange, name, reminder,
  setRecords, lastTime = null, equipment = null, elapsedSeconds = 0, superset, onDetail, onSwap,
}: FocusExerciseProps) {
  const unit = useWeightUnit()
  const [warming, setWarming] = useState(false)
  const warmupTrigger = useRef<HTMLButtonElement>(null)
  const nameButton = useRef<HTMLButtonElement>(null)
  const sessions = useLiveQuery(() => db.workoutSessions.toArray(), [])
  const target = prescription(exercise)
  const exerciseKey: ExerciseKey = exercise.exerciseId != null
    ? { exerciseId: exercise.exerciseId }
    : exercise.customName != null ? { customName: exercise.customName } : { exerciseId: '' }
  const heading = name === undefined ? 'Resolving exercise name…' : (name ?? exercise.customName ?? 'Exercise')
  const { observed, observedPerHand, rack, ambiguousKind } = useRack(sessionId, placeId, exerciseKey, null, defaultPerSide(equipment))
  const reason = usePrescriptionReason(session, exercise)
  const live = exercise.sets.find((set) => !set.completed)
  const workingKg = exercise.sets.find(set => set.setType !== 'WARMUP')?.weightKg ?? 0
  const barKg = equipment === 'barbell' ? rack?.kind === 'BARBELL' && baseOf(rack) > 0
    ? storableKgIn(baseOf(rack), unitOf(rack)) : fromDisplay(unit === 'lb' ? 45 : 20, unit) : null
  const rungs = warmupRungs(workingKg, { barKg, tier: tier({
    baseKg: workingKg, bodyweight: exercise.bodyweight, perSide: exercise.sets[0]?.perSide ?? false,
    equipment, unit, exerciseId: exercise.exerciseId ?? '', sessions: sessions ?? [],
    place: placeId ? { id: placeId, name: placeName ?? 'this place', rack: rack == null ? null : [rack] } : null,
  }) })
  const canWarmup = !readOnly && exercise.kind === 'STRENGTH' && !exercise.bodyweight
    && equipment !== 'body only' && equipment !== 'bodyweight' && workingKg > (barKg ?? 0)
    && !exercise.sets.some(set => set.completed || set.setType === 'WARMUP') && rungs.length > 0
    && exercise.sets.length + rungs.length <= 100
  return <section className="px-5 pb-6">
    {target != null && <p className="text-xs uppercase tracking-widest text-ink-dim">{target}</p>}
    {<header className="flex items-center justify-between gap-2">
      <button ref={nameButton} type="button" onClick={(event) => onDetail(event.currentTarget)}
        className={`${TOUCH_MIN_CLASS} inline-flex items-center gap-2 text-left text-2xl font-semibold`}>{heading}<Icon name="info" className="size-4 shrink-0 text-ink-dim" /></button>
      {!readOnly && <button type="button" onClick={(event) => onSwap(event.currentTarget)}
        className={`${TOUCH_MIN_CLASS} inline-flex shrink-0 items-center gap-2 rounded-control border border-line-strong px-3 text-sm text-ink-dim`}><Icon name="swap" className="size-4" />Swap</button>}
    </header>}
    <PrescriptionReason result={reason} placeId={placeId || null} />
    {lastTime != null && lastTime.sets.length > 0
      && <p className="text-sm text-ink-dim">Last time · {formatDayMonth(lastTime.performedOn)}: <span className="font-condensed text-[15px] font-semibold leading-[18px] tracking-[.02em] tabular-nums text-ink">{lastTime.sets.map(set => setLabel(set, unit, true)).join(' · ')}</span></p>}
    {exercise.note != null && exercise.note !== ''
      && <div className="my-2 grid gap-0.5 border-l-2 border-line-strong py-0.5 pl-3">
        <div className="flex items-center justify-between gap-2">
          <span className="text-xs uppercase tracking-widest text-ink-dim">Cue</span>
          {!readOnly && <button type="button" onClick={() => onDetail(nameButton.current!)}
            className={`${TOUCH_MIN_CLASS} text-sm text-ink-dim`}>Edit</button>}
        </div>
        <p className="whitespace-pre-line text-[15px] leading-5">{exercise.note}</p>
      </div>}
    {!readOnly && (exercise.note == null || exercise.note === '')
      && <button type="button" onClick={() => onDetail(nameButton.current!)}
        className={`${TOUCH_MIN_CLASS} text-sm font-semibold`}>Add a note</button>}
    {superset != null && <p className="my-2 border-l-2 border-ink-dim pl-3 text-sm text-ink-dim">{superset}</p>}
    {!readOnly && reminder != null && <p role="note" className="my-2 border border-line bg-surface p-3 text-sm text-warn">{formatReminderNote(reminder)}</p>}
    {!readOnly && <div className="mt-3 border border-line bg-surface p-3">
      <LoadVisual equipment={equipment} perSide={live?.perSide ?? false} weightKg={live?.weightKg ?? null} bodyweight={exercise.bodyweight}
        kind={exercise.kind} rack={rack} rackOff={ambiguousKind != null} elapsedSeconds={elapsedSeconds} />
    </div>}
    {!readOnly && ambiguousKind != null && <p role="note" className="my-2 border border-line bg-surface p-3 text-sm text-warn">{`Two ${pairName(ambiguousKind)} at this place, so rack suggestions are off. Remove one in Places.`}</p>}
    <SetLedger setRecords={setRecords} exercise={exercise} equipment={equipment} readOnly={readOnly} rack={rack} rackOff={ambiguousKind != null} observed={observed}
      observedPerHand={observedPerHand} sessionId={sessionId} exerciseName={heading} onSetChange={onSetChange} />
    {!readOnly && <div className="mt-3 flex gap-3">
      {canWarmup && <button ref={warmupTrigger} type="button" onClick={() => setWarming(true)}
        className={`${TOUCH_MIN_CLASS} w-full border border-line-strong text-sm`}>Add warm-ups</button>}
      <button type="button" onClick={() => onExerciseChange(exercise.id, (latest) => ({ sets: [...latest.sets, nextSet(latest.sets, uuidv7, equipment)] }))}
        className={`${TOUCH_MIN_CLASS} w-full border border-dashed border-line-strong text-sm text-ink-dim`}>Add set</button>
    </div>}
    {warming && canWarmup && <WarmupSheet rungs={rungs} workingKg={workingKg} barKg={barKg} rack={rack} placeName={placeName}
      maxSets={100 - exercise.sets.length} returnFocus={warmupTrigger} onClose={() => setWarming(false)}
      onAdd={chosen => { onExerciseChange(exercise.id, latest => addWarmups(latest, chosen, uuidv7, equipment)); setWarming(false) }} />}
    {exercise.kind === 'STRENGTH' && <div className="mt-4 flex flex-wrap items-center justify-between gap-2 border border-line px-3 text-sm text-ink-dim">
      {observed != null && <span>Learned at {placeName ?? 'this place'} from {observed.sessions} sessions · {observed.smallestJumpKg == null ? `— ${unit}` : formatWeight(observed.smallestJumpKg, unit)} jumps</span>}
      <Link to={`/settings/places/${placeId}/equipment`} className={`${TOUCH_MIN_CLASS} inline-flex items-center`}>Describe this rack instead</Link>
    </div>}
  </section>
}
