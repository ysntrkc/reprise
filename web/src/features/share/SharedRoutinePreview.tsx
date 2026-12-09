import type { SharedRoutine } from './api'
import { entryFigure } from '../routine/perSet'

const caption = 'text-sm text-ink-dim'
const kinds = { STRENGTH: 'Strength', CARDIO: 'Cardio', HOLD: 'Hold' } as const

/** The shared payload contains prescriptions only; this preview never reads the local history. */
export default function SharedRoutinePreview({ routine }: { routine: SharedRoutine }) {
  const exercises = routine.exercises ?? []
  return <div>
    <h3 className="font-condensed text-3xl font-semibold">{routine.routineName}</h3>
    <p className={caption}>From {routine.sharedBy?.displayName} · {exercises.length} {exercises.length === 1 ? 'exercise' : 'exercises'}</p>
    {routine.description && <p className="mt-3">{routine.description}</p>}
    <ol className="mt-4">
      {exercises.map((exercise, index) => {
        const group = exercise.supersetGroup
        const members = group == null ? [] : exercises.flatMap((entry, position) => entry.supersetGroup === group ? [position + 1] : [])
        const target = exercise.targetSetReps != null ? `${entryFigure(exercise)} reps`
          : exercise.targetReps != null ? `${exercise.targetReps} reps`
          : exercise.targetDurationSeconds != null ? `${exercise.targetDurationSeconds} s` : null
        const targets = [
          exercise.kind && kinds[exercise.kind],
          exercise.bodyweight ? 'bodyweight' : undefined,
          target != null ? `${exercise.targetSetReps == null && exercise.targetSets != null ? `${exercise.targetSets} × ` : ''}${target}`
            : exercise.targetSets != null ? `${exercise.targetSets} ${exercise.targetSets === 1 ? 'set' : 'sets'}` : undefined,
          exercise.targetRestSeconds != null ? `rest ${exercise.targetRestSeconds} s` : undefined,
        ].filter(Boolean).join(' · ')
        return <li key={index} className={`border-b border-line py-3 ${group != null ? 'border-l-2 border-l-line-strong pl-3' : ''}`}>
          {members.length > 1 && members[0] === index + 1 && <p className="mb-2 text-xs uppercase tracking-widest text-ink-dim">Superset · {members.join(' + ')}</p>}
          <b className="block">{index + 1} · {exercise.name}</b>
          <p className={caption}>{targets}</p>
          {exercise.note && <p className={caption}>{exercise.note}</p>}
        </li>
      })}
    </ol>
    <p className={`mt-4 ${caption}`}>You get your own copy. Later edits to {routine.sharedBy?.displayName}’s routine do not change it.</p>
  </div>
}
