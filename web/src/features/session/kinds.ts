import type { LoggingKind } from './types'

/**
 * Mirrors the server's three entry kinds (`RoutineExerciseKind`, `SessionExerciseKind`,
 * `ExerciseKind`). The routine editor and session card share these kind picker options.
 */
export const LOGGING_KINDS: ReadonlyArray<{ value: LoggingKind; label: string }> = [
  { value: 'STRENGTH', label: 'Strength' },
  { value: 'CARDIO', label: 'Cardio' },
  { value: 'HOLD', label: 'Hold' },
]

export function asLoggingKind(value: unknown): LoggingKind {
  return LOGGING_KINDS.some((kind) => kind.value === value) ? (value as LoggingKind) : 'STRENGTH'
}

export function defaultPerSide(equipment: unknown): boolean {
  return equipment === 'dumbbell'
}
