import { useMemo } from 'react'
import { useSessionHistory } from '../../session/hooks/useSessionHistory'
import { exerciseUsage, type ExerciseUsage } from '../usage'

export type { ExerciseUsage } from '../usage'

const NONE: ExerciseUsage = { ids: [], lastDone: new Map(), sessions: new Map() }

/** Catalogue exercises the user has logged; empty until the mirror has been read. */
export function useExerciseUsage(): ExerciseUsage {
  const history = useSessionHistory()
  return useMemo(() => (history === undefined ? NONE : exerciseUsage(history.entries)), [history])
}
