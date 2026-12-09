import { isUuid } from '../../lib/uuidv7'
import { EMPTY_CRITERIA, type ExerciseFilter, type SessionCriteria } from './history'

/**
 * The query string is user-editable input and therefore a system boundary. Every reader below
 * validates, and an unreadable value leaves its dimension unconstrained — never a thrown error and
 * never a blank screen (spec §4).
 */
const ISO_DATE = /^\d{4}-\d{2}-\d{2}$/

function readExercise(params: URLSearchParams): ExerciseFilter | null {
  const exerciseId = params.get('exerciseId')
  // A hand-edited URL can carry both. The catalogue id wins, so the result is deterministic
  // rather than dependent on parameter order.
  if (exerciseId !== null && isUuid(exerciseId)) return { kind: 'catalogue', exerciseId: exerciseId.toLowerCase() }

  const customName = params.get('customName')
  if (customName !== null && customName.trim() !== '') return { kind: 'custom', customName }

  return null
}

export function criteriaFromParams(params: URLSearchParams): SessionCriteria {
  const date = (key: string): string | null => {
    const value = params.get(key)
    return value !== null && ISO_DATE.test(value) ? value : null
  }
  const placeIdParam = params.get('placeId')
  const placeId = placeIdParam !== null && isUuid(placeIdParam) ? placeIdParam.toLowerCase() : null
  const routineId = params.get('routineId')

  return {
    ...EMPTY_CRITERIA,
    from: date('from'),
    to: date('to'),
    placeId,
    routineId: routineId !== null && isUuid(routineId) ? routineId.toLowerCase() : null,
    exercise: readExercise(params),
  }
}

/** Unset dimensions are omitted entirely, so an unfiltered list has a clean URL. */
export function paramsFromCriteria(criteria: SessionCriteria): URLSearchParams {
  const params = new URLSearchParams()
  if (criteria.from !== null) params.set('from', criteria.from)
  if (criteria.to !== null) params.set('to', criteria.to)
  if (criteria.placeId !== null) params.set('placeId', criteria.placeId)
  if (criteria.routineId !== null) params.set('routineId', criteria.routineId)
  if (criteria.exercise !== null) {
    if (criteria.exercise.kind === 'catalogue') {
      params.set('exerciseId', criteria.exercise.exerciseId)
    } else {
      params.set('customName', criteria.exercise.customName)
    }
  }
  return params
}
