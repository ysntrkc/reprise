import { useLiveQuery } from 'dexie-react-hooks'
import { db } from '../../db/schema'
import type { SessionExerciseDraft } from '../session/types'
import { toSymptomEntryRow, toSymptomIssueRow } from './queries'
import { reminderFor, type Reminder, type ReminderContext } from './reminder'

export type SessionForReminders = {
  id: string
  performedOn: string
  exercises: readonly SessionExerciseDraft[]
}

export type ExerciseReminders = ReadonlyMap<string, Reminder>

export function useExerciseReminders(session: SessionForReminders | null): ExerciseReminders {
  const mirrored = useLiveQuery(async () => Promise.all([
    db.symptomEntries.toArray(),
    db.symptomIssues.toArray(),
  ]), [])

  if (session == null || mirrored == null) {
    return new Map()
  }

  const entries = mirrored[0].filter((row) => row.deletedAt == null).map(toSymptomEntryRow)
  const issues = mirrored[1].filter((row) => row.deletedAt == null).map(toSymptomIssueRow)

  const context: ReminderContext = {
    entries,
    issues,
    sessionId: session.id,
    performedOn: session.performedOn,
  }

  const reminders = new Map<string, Reminder>()
  for (const exercise of session.exercises) {
    const reminder = reminderFor(exercise, context)
    if (reminder != null) {
      reminders.set(exercise.id, reminder)
    }
  }

  return reminders
}
