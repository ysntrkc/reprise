import { uuidv7 } from '../../lib/uuidv7'
import { clearDangling } from '../../lib/supersets'
import type { LoggingKind } from '../session/types'
import type { RoutineDraft, RoutineExerciseDraft } from './writes'

export type SessionRowData = Record<string, unknown>

export type ComposedRoutine = Omit<RoutineDraft, 'exercises'> & {
  exercises: Omit<RoutineExerciseDraft, 'id'>[]
}

const MAX_NAME_LENGTH = 120

/**
 * Character.isWhitespace in Java:
 * - Unicode space character (category Zs, Zl, Zp) except no-break spaces (U+00A0, U+2007, U+202F)
 * - ASCII control whitespace: \t (0x09), \n (0x0A), \v (0x0B), \f (0x0C), \r (0x0D)
 * - ASCII file/group/record/unit separators: 0x1C–0x1F
 */
export function isJavaWhitespace(codeUnit: number): boolean {
  return (
    (codeUnit >= 0x0009 && codeUnit <= 0x000d) ||
    (codeUnit >= 0x001c && codeUnit <= 0x001f) ||
    codeUnit === 0x0020 ||
    codeUnit === 0x1680 ||
    (codeUnit >= 0x2000 && codeUnit <= 0x2006) ||
    (codeUnit >= 0x2008 && codeUnit <= 0x200a) ||
    codeUnit === 0x2028 ||
    codeUnit === 0x2029 ||
    codeUnit === 0x205f ||
    codeUnit === 0x3000
  )
}

export function stripJava(str: string): string {
  let start = 0
  while (start < str.length && isJavaWhitespace(str.charCodeAt(start))) {
    start++
  }
  let end = str.length
  while (end > start && isJavaWhitespace(str.charCodeAt(end - 1))) {
    end--
  }
  return str.slice(start, end)
}

export function defaultRoutineName(session: SessionRowData): string {
  const note = session.note
  // Java's isBlank() is strip().isEmpty(), so one strip decides both.
  const trimmed = typeof note === 'string' ? stripJava(note) : ''
  if (trimmed.length > 0) {
    return trimmed.length > MAX_NAME_LENGTH ? trimmed.slice(0, MAX_NAME_LENGTH) : trimmed
  }
  return `Session of ${String(session.performedOn)}`
}

/**
 * Finds the most frequent non-null value, breaking ties by first occurrence.
 * Map iteration order matches insertion order, mirroring Java's LinkedHashMap.
 */
function modal<T>(values: T[]): T | undefined {
  const counts = new Map<T, number>()
  for (const v of values) {
    if (v != null) {
      counts.set(v, (counts.get(v) ?? 0) + 1)
    }
  }
  let winner: T | undefined
  let best = 0
  for (const [val, count] of counts.entries()) {
    if (count > best) {
      best = count
      winner = val
    }
  }
  return winner
}

function legacyTargetReps(eligible: Array<Record<string, unknown>>): string | undefined {
  const numericReps: number[] = []
  for (const set of eligible) {
    if (typeof set.reps === 'number' && Number.isFinite(set.reps)) {
      numericReps.push(set.reps)
    }
  }

  if (numericReps.length > 0) {
    const min = Math.min(...numericReps)
    const max = Math.max(...numericReps)
    return min === max ? String(min) : `${min}-${max}`
  }

  const labels: string[] = []
  for (const set of eligible) {
    if (set.repsLabel != null && typeof set.repsLabel === 'string') {
      labels.push(set.repsLabel)
    }
  }
  return modal(labels)
}

/** One session entry as the factory turns it into a routine entry; B2 reuses it for added exercises. */
export function composeEntry(entry: Record<string, unknown>): Omit<RoutineExerciseDraft, 'id'> {
  const sets = (entry.sets as Array<Record<string, unknown>> | undefined) ?? []
  const eligible = sets.filter((set) => set.setType !== 'WARMUP')

  const exercise: Omit<RoutineExerciseDraft, 'id'> = {
    exerciseId: entry.exerciseId != null ? (entry.exerciseId as string) : null,
    orderIndex: entry.orderIndex as number,
    kind: (entry.kind as LoggingKind) ?? 'STRENGTH',
    bodyweight: Boolean(entry.bodyweight),
    supersetGroup: entry.supersetGroup != null ? (entry.supersetGroup as string) : null,
  }

  if (entry.customName != null) {
    exercise.customName = entry.customName as string
  }

  if (entry.note != null) {
    exercise.note = entry.note as string
  }

  if (eligible.length > 0) {
    exercise.targetSets = eligible.length

    if (exercise.kind === 'STRENGTH') {
      const elements: string[] = []
      let allHaveElement = true
      for (const set of eligible) {
        if (typeof set.reps === 'number' && Number.isFinite(set.reps)) {
          elements.push(String(set.reps))
        } else if (typeof set.repsLabel === 'string' && stripJava(set.repsLabel).length > 0) {
          elements.push(set.repsLabel)
        } else {
          allHaveElement = false
          break
        }
      }

      if (allHaveElement) {
        const allEqual = elements.every((el) => el === elements[0])
        if (allEqual) {
          exercise.targetReps = elements[0]
        } else {
          exercise.targetSetReps = elements
        }
      } else {
        const reps = legacyTargetReps(eligible)
        if (reps != null) {
          exercise.targetReps = reps
        }
      }
    } else {
      const reps = legacyTargetReps(eligible)
      if (reps != null) {
        exercise.targetReps = reps
      }
    }
  }

  const rests: number[] = []
  for (const set of eligible) {
    if (typeof set.restSeconds === 'number' && Number.isFinite(set.restSeconds)) {
      rests.push(set.restSeconds)
    }
  }
  const winnerRest = modal(rests)
  if (winnerRest != null) {
    exercise.targetRestSeconds = winnerRest
  }

  return exercise
}

export function composeFromSession(
  session: SessionRowData,
  name: string | null,
): ComposedRoutine {
  const sessionExercises = (session.exercises as Array<Record<string, unknown>> | undefined) ?? []
  const exercises = sessionExercises.map(composeEntry)

  const routine: ComposedRoutine = {
    name: name != null ? name : defaultRoutineName(session),
    exercises,
  }

  if (session.placeId != null) {
    routine.placeId = session.placeId as string
  }

  return routine
}

export function routineFromSession(
  session: SessionRowData,
  name: string,
): RoutineDraft {
  const composed = composeFromSession(session, name)
  const sorted = [...composed.exercises].sort((a, b) => a.orderIndex - b.orderIndex)
  const withIds: RoutineExerciseDraft[] = sorted.map((entry, index) => ({
    ...entry,
    id: uuidv7(),
    orderIndex: index,
  }))
  const exercises = clearDangling(withIds)

  return {
    ...composed,
    exercises,
  }
}
