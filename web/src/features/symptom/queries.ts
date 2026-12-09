import { useLiveQuery } from 'dexie-react-hooks'
import { db, type PushableEntityType } from '../../db/schema'
import { selectEntries, selectIssues, toSymptomEntryRow, toSymptomIssueRow } from './diary'
import type { SymptomEntryRow, SymptomIssueRow } from './model'

export type SymptomLink = 'session' | 'exercise' | 'issue'
export type BrokenLinks = {
  status: 'ok' | 'broken' | 'not-accepted-yet'
  links: SymptomLink[]
}

export { toSymptomEntryRow, toSymptomIssueRow }

export function useSymptomEntries(
  filter: { region?: string; issueId?: string } = {},
): SymptomEntryRow[] | undefined {
  return useLiveQuery(async () => {
    const rows = filter.issueId == null
      ? await db.symptomEntries.toArray()
      : await db.symptomEntries.where('data.issueId').equals(filter.issueId).toArray()
    return selectEntries(rows, filter)
  }, [filter.region, filter.issueId])
}

export function useSymptomIssues(): SymptomIssueRow[] | undefined {
  return useLiveQuery(async () => {
    const rows = await db.symptomIssues.toArray()
    return selectIssues(rows)
  })
}

export function useWaitingSymptomIds(): Set<string> {
  const ids = useLiveQuery(async () => {
    const rows = await db.outbox.toArray()
    return rows
      .filter((row) =>
        row.entityType === 'SYMPTOM_ENTRY' &&
        row.waitingOn === 'UNRESOLVED_REFERENCE')
      .map((row) => row.entityId)
  })
  return new Set(ids ?? [])
}

async function locallyBroken(
  type: PushableEntityType,
  id: string,
  exists: boolean,
): Promise<boolean> {
  if (!exists) return true
  const letters = await db.deadLetters.toArray()
  return letters.some((letter) => letter.entityType === type && letter.entityId === id)
}

export function useBrokenLinks(symptomId: string): BrokenLinks | undefined {
  return useLiveQuery(async () => {
    const row = await db.symptomEntries.get(symptomId)
    if (row == null) return { status: 'ok', links: [] }
    const waitingMutation = await db.outbox.get(['SYMPTOM_ENTRY', symptomId])
    const waiting = waitingMutation?.waitingOn === 'UNRESOLVED_REFERENCE'
    if (!waiting) return { status: 'ok', links: [] }

    const links: SymptomLink[] = []
    const sessionId = row.data.relatedSessionId
    const exerciseId = row.data.relatedExerciseId
    const issueId = row.data.issueId
    if (typeof sessionId === 'string') {
      const session = await db.workoutSessions.get(sessionId)
      const sessionExists = session != null
      if (await locallyBroken('WORKOUT_SESSION', sessionId, sessionExists)) {
        links.push('session')
      }
    }
    if (typeof exerciseId === 'string') {
      const exercise = await db.exercises.get(exerciseId)
      const exerciseExists = exercise != null
      if (!exerciseExists) {
        links.push('exercise')
      }
    }
    if (typeof issueId === 'string') {
      const issueRow = await db.symptomIssues.get(issueId)
      const issueExists = issueRow != null
      if (await locallyBroken('SYMPTOM_ISSUE', issueId, issueExists)) {
        links.push('issue')
      }
    }
    return {
      status: links.length > 0 ? 'broken' : 'not-accepted-yet',
      links,
    }
  }, [symptomId])
}
