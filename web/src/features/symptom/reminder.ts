import type { SessionExerciseDraft } from '../session/types'
import { dayNumber, parseIsoDate } from '../stats/dates'
import type { SymptomEntryRow, SymptomIssueRow } from './model'
import { regionLabel } from './regions'

export type Reminder = {
  entry: SymptomEntryRow
  issueTitle: string | null
  otherCount: number
  daysAgo: number
}

export type ReminderContext = {
  entries: readonly SymptomEntryRow[]
  issues: readonly SymptomIssueRow[]
  sessionId: string
  performedOn: string
}

function concernsExercise(exercise: SessionExerciseDraft, entry: SymptomEntryRow): boolean {
  if (exercise.exerciseId != null && exercise.exerciseId.trim().length > 0) {
    return entry.relatedExerciseId != null && entry.relatedExerciseId === exercise.exerciseId
  }
  if (exercise.customName != null) {
    const cardName = exercise.customName.trim().toLowerCase()
    if (cardName.length === 0) return false
    if (entry.customExerciseName == null) return false
    const entryName = entry.customExerciseName.trim().toLowerCase()
    return cardName === entryName
  }
  return false
}

type FiringCandidate = {
  entry: SymptomEntryRow
  issueTitle: string | null
  daysAgo: number
}

export function reminderFor(
  exercise: SessionExerciseDraft,
  context: ReminderContext,
): Reminder | null {
  const referenceDate = parseIsoDate(context.performedOn)
  if (referenceDate == null) return null
  const referenceDayNumber = dayNumber(referenceDate)

  const candidates: FiringCandidate[] = []

  for (const entry of context.entries) {
    if (entry.deletedAt != null) continue
    if (!concernsExercise(exercise, entry)) continue
    if (entry.relatedSessionId != null && entry.relatedSessionId === context.sessionId) {
      continue
    }

    const entryDate = parseIsoDate(entry.occurredOn)
    if (entryDate == null) continue
    const daysAgo = referenceDayNumber - dayNumber(entryDate)
    if (daysAgo < 0) continue

    let activeIssue: SymptomIssueRow | null = null
    if (entry.issueId != null && entry.issueId.trim().length > 0) {
      const found = context.issues.find((issue) => issue.id === entry.issueId)
      if (found != null && found.deletedAt == null) {
        activeIssue = found
      }
    }

    if (activeIssue != null) {
      if (activeIssue.resolvedOn != null) {
        continue
      }
      const title = activeIssue.title != null && activeIssue.title.trim().length > 0
        ? activeIssue.title
        : null
      candidates.push({ entry, issueTitle: title, daysAgo })
    } else {
      if (daysAgo <= 13) {
        candidates.push({ entry, issueTitle: null, daysAgo })
      }
    }
  }

  candidates.sort((a, b) =>
    b.entry.occurredOn.localeCompare(a.entry.occurredOn) ||
    b.entry.updatedAt.localeCompare(a.entry.updatedAt),
  )

  const [winner] = candidates
  if (winner == null) return null
  return {
    entry: winner.entry,
    issueTitle: winner.issueTitle,
    otherCount: candidates.length - 1,
    daysAgo: winner.daysAgo,
  }
}

export function formatReminderNote(reminder: Reminder): string {
  let when = `${reminder.daysAgo} days ago`
  if (reminder.daysAgo === 0) {
    when = 'today'
  } else if (reminder.daysAgo === 1) {
    when = 'yesterday'
  }
  const region = regionLabel(reminder.entry.bodyRegion)
  let text = `⚠ ${region} · severity ${reminder.entry.severity} · ${when}`
  if (reminder.issueTitle != null) {
    text += ` · ${reminder.issueTitle}`
  }
  if (reminder.otherCount > 0) {
    text += ` (+${reminder.otherCount} more)`
  }
  return text
}
