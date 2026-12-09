import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'
import type { SessionExerciseDraft } from '../session/types'
import { formatIsoDay } from '../stats/dates'
import type { SymptomEntryRow, SymptomIssueRow } from './model'
import { formatReminderNote, reminderFor, type Reminder, type ReminderContext } from './reminder'

const SESSION = '018f0000-0000-7000-8000-000000000099'
const EXERCISE = '018f0000-0000-7000-8000-000000000001'
const ISSUE = '018f0000-0000-7000-8000-000000000050'

function exerciseCard(overrides: Partial<SessionExerciseDraft> = {}): SessionExerciseDraft {
  return {
    id: '018f0000-0000-7000-8000-000000000010',
    exerciseId: EXERCISE,
    customName: null,
    orderIndex: 0,
    kind: 'STRENGTH',
    bodyweight: false,
    supersetGroup: null,
    targetSets: 3,
    targetReps: 10,
    targetWeightKg: 60,
    targetDurationSeconds: null,
    targetRestSeconds: 90,
    note: null,
    sets: [],
    ...overrides,
  }
}

let entrySequence = 1

function entry(
  occurredOn: string,
  overrides: Partial<SymptomEntryRow> = {},
): SymptomEntryRow {
  const idSuffix = String(entrySequence++).padStart(12, '0')
  return {
    id: `018f0000-0000-7000-8000-${idSuffix}`,
    occurredOn,
    bodyRegion: 'KNEE_LEFT',
    severity: 4,
    description: undefined,
    relatedSessionId: undefined,
    relatedExerciseId: EXERCISE,
    customExerciseName: undefined,
    issueId: undefined,
    version: 1,
    updatedAt: `${occurredOn}T10:00:00Z`,
    deletedAt: undefined,
    ...overrides,
  }
}

function issue(
  resolvedOn: string | undefined = undefined,
  overrides: Partial<SymptomIssueRow> = {},
): SymptomIssueRow {
  return {
    id: ISSUE,
    title: 'Knee recovery',
    bodyRegion: 'KNEE_LEFT',
    openedOn: '2026-01-01',
    resolvedOn,
    version: 1,
    updatedAt: '2026-01-01T10:00:00Z',
    deletedAt: undefined,
    ...overrides,
  }
}

function context(
  entries: readonly SymptomEntryRow[],
  issues: readonly SymptomIssueRow[],
  overrides: Partial<ReminderContext> = {},
): ReminderContext {
  return {
    entries,
    issues,
    sessionId: SESSION,
    performedOn: '2026-09-27',
    ...overrides,
  }
}

describe('reminderFor', () => {
  it('should_fireAtDayMinus13ButNotMinus14_when_standalone', () => {
    // Given
    const card = exerciseCard()

    // When
    const dayMinus13 = reminderFor(card, context([entry('2026-09-14')], []))
    const dayMinus14 = reminderFor(card, context([entry('2026-09-13')], []))

    // Then
    expect(dayMinus13).not.toBeNull()
    expect(dayMinus13?.daysAgo).toBe(13)
    expect(dayMinus13?.issueTitle).toBeNull()
    expect(dayMinus13?.otherCount).toBe(0)
    expect(dayMinus14).toBeNull()
  })

  it('should_ignoreAnEntryAfterTheSessionDay_when_reopened', () => {
    // Given
    const card = exerciseCard()

    // When
    const tomorrowStandalone = reminderFor(card, context([entry('2026-09-28')], []))
    const futureEntries = [entry('2026-09-28', { issueId: ISSUE })]
    const futureWithOpenIssue = reminderFor(
      card,
      context(futureEntries, [issue(undefined)]),
    )

    // Then
    expect(tomorrowStandalone).toBeNull()
    expect(futureWithOpenIssue).toBeNull()
  })

  it('should_fallBackToRecentStandalone_when_issueIsMissing', () => {
    // Given
    const card = exerciseCard()

    // When
    const recentMissingIssue = reminderFor(
      card,
      context([entry('2026-09-14', { issueId: ISSUE })], []),
    )
    const oldMissingIssue = reminderFor(
      card,
      context([entry('2026-09-13', { issueId: ISSUE })], []),
    )

    // Then
    expect(recentMissingIssue).not.toBeNull()
    expect(recentMissingIssue?.daysAgo).toBe(13)
    expect(recentMissingIssue?.issueTitle).toBeNull()
    expect(oldMissingIssue).toBeNull()
  })

  it('should_fireRegardlessOfAge_when_issueIsOpen', () => {
    // Given
    const card = exerciseCard()
    const openIssue = issue(undefined)

    // When
    const oldEntries = [entry('2026-01-01', { issueId: ISSUE })]
    const reminder = reminderFor(
      card,
      context(oldEntries, [openIssue]),
    )

    // Then
    expect(reminder).not.toBeNull()
    expect(reminder?.issueTitle).toBe('Knee recovery')
    expect(reminder?.entry.occurredOn).toBe('2026-01-01')
    expect(formatIsoDay(reminder!.entry.occurredOn)).toBe(formatIsoDay('2026-01-01'))
  })

  it('should_neverFire_when_issueIsResolved', () => {
    // Given
    const card = exerciseCard()
    const resolvedIssue = issue('2026-09-26')

    // When
    const recentEntries = [entry('2026-09-26', { issueId: ISSUE })]
    const reminder = reminderFor(
      card,
      context(recentEntries, [resolvedIssue]),
    )

    // Then
    expect(reminder).toBeNull()
  })

  it('should_neverFire_when_entryIsRecordedInSameSession', () => {
    // Given
    const card = exerciseCard()

    // When
    const sameSessionStandalone = reminderFor(
      card,
      context([entry('2026-09-27', { relatedSessionId: SESSION })], []),
    )
    const sameSessionEntries = [
      entry('2026-09-27', { relatedSessionId: SESSION, issueId: ISSUE }),
    ]
    const sameSessionWithOpenIssue = reminderFor(
      card,
      context(sameSessionEntries, [issue(undefined)]),
    )

    // Then
    expect(sameSessionStandalone).toBeNull()
    expect(sameSessionWithOpenIssue).toBeNull()
  })

  it('should_excludeTombstonedEntriesAndIssues_when_evaluating', () => {
    // Given
    const card = exerciseCard()
    const tombstonedEntry = entry('2026-09-27', {
      deletedAt: '2026-09-27T08:00:00Z',
    })
    const tombstonedIssue = issue(undefined, {
      deletedAt: '2026-09-20T12:00:00Z',
    })

    // When
    const fromTombstonedEntry = reminderFor(card, context([tombstonedEntry], []))
    const oldEntries = [entry('2026-01-01', { issueId: ISSUE })]
    const oldWithTombstonedIssue = reminderFor(
      card,
      context(oldEntries, [tombstonedIssue]),
    )
    const recentEntries = [entry('2026-09-14', { issueId: ISSUE })]
    const recentWithTombstonedIssue = reminderFor(
      card,
      context(recentEntries, [tombstonedIssue]),
    )
    const rawMirroredRows = [
      { id: '1', deletedAt: '2026-09-27T08:00:00Z', data: entry('2026-09-27') },
      { id: '2', deletedAt: undefined, data: entry('2026-09-26') },
    ]
    const flattened = rawMirroredRows
      .filter((row) => row.deletedAt == null)
      .map((row) => row.data)
    const fromFlattened = reminderFor(card, context(flattened, []))

    // Then
    expect(fromTombstonedEntry).toBeNull()
    expect(oldWithTombstonedIssue).toBeNull()
    expect(recentWithTombstonedIssue).not.toBeNull()
    expect(recentWithTombstonedIssue?.issueTitle).toBeNull()
    expect(recentWithTombstonedIssue?.daysAgo).toBe(13)
    expect(fromFlattened).not.toBeNull()
    expect(fromFlattened?.entry.occurredOn).toBe('2026-09-26')
  })

  it('should_isolateCatalogueIdAndCustomName_when_matchingExercise', () => {
    // Given
    const catalogueCard = exerciseCard({
      exerciseId: EXERCISE,
      customName: null,
    })
    const namedCard = exerciseCard({
      exerciseId: null,
      customName: 'Barbell Squat',
    })

    // When
    const catalogueMatch = reminderFor(
      catalogueCard,
      context([entry('2026-09-26', { relatedExerciseId: EXERCISE })], []),
    )
    const otherIdEntry = [
      entry('2026-09-26', { relatedExerciseId: 'other-id' }),
    ]
    const catalogueMismatch = reminderFor(
      catalogueCard,
      context(otherIdEntry, []),
    )
    const namedOnlyEntry = [
      entry('2026-09-26', { relatedExerciseId: undefined, customExerciseName: 'Barbell Squat' }),
    ]
    const catalogueNoNameMatch = reminderFor(
      catalogueCard,
      context(namedOnlyEntry, []),
    )
    const namedMatch = reminderFor(
      namedCard,
      context(namedOnlyEntry, []),
    )
    const idOnlyEntry = [
      entry('2026-09-26', { relatedExerciseId: EXERCISE, customExerciseName: undefined }),
    ]
    const namedNoIdMatch = reminderFor(
      namedCard,
      context(idOnlyEntry, []),
    )

    // Then
    expect(catalogueMatch).not.toBeNull()
    expect(catalogueMismatch).toBeNull()
    expect(catalogueNoNameMatch).toBeNull()
    expect(namedMatch).not.toBeNull()
    expect(namedNoIdMatch).toBeNull()
  })

  it('should_matchTrimmedCaseInsensitiveName_when_cardIsNamed', () => {
    // Given
    const card = exerciseCard({
      exerciseId: null,
      customName: '  Barbell Squat  ',
    })

    // When
    const lowerEntry = [
      entry('2026-09-26', { relatedExerciseId: undefined, customExerciseName: 'barbell squat' }),
    ]
    const lowercaseMatch = reminderFor(
      card,
      context(lowerEntry, []),
    )
    const upperEntry = [
      entry('2026-09-26', { relatedExerciseId: undefined, customExerciseName: '  BARBELL SQUAT ' }),
    ]
    const uppercasePaddedMatch = reminderFor(
      card,
      context(upperEntry, []),
    )
    const otherEntry = [
      entry('2026-09-26', { relatedExerciseId: undefined, customExerciseName: 'Front Squat' }),
    ]
    const differentName = reminderFor(
      card,
      context(otherEntry, []),
    )

    // Then
    expect(lowercaseMatch).not.toBeNull()
    expect(uppercasePaddedMatch).not.toBeNull()
    expect(differentName).toBeNull()
  })

  it('should_handleNullishFieldsSafely_when_mirroredRowsHaveUndefined', () => {
    // Given
    const card = exerciseCard({
      exerciseId: null,
      customName: 'Leg Press',
    })
    const entryWithUndefined = {
      id: '018f0000-0000-7000-8000-000000000001',
      occurredOn: '2026-09-26',
      bodyRegion: 'THIGH_LEFT',
      severity: 5,
      version: 1,
      updatedAt: '2026-09-26T10:00:00Z',
      description: undefined,
      relatedSessionId: undefined,
      relatedExerciseId: undefined,
      customExerciseName: 'leg press',
      issueId: undefined,
      deletedAt: undefined,
    } as unknown as SymptomEntryRow

    const issueWithUndefined = {
      id: ISSUE,
      title: 'Leg issue',
      openedOn: '2026-09-01',
      version: 1,
      updatedAt: '2026-09-01T10:00:00Z',
      bodyRegion: undefined,
      resolvedOn: undefined,
      deletedAt: undefined,
    } as unknown as SymptomIssueRow

    // When
    const standaloneResult = reminderFor(card, context([entryWithUndefined], []))
    const linkedEntries = [{ ...entryWithUndefined, issueId: ISSUE }]
    const issueResult = reminderFor(
      card,
      context(linkedEntries, [issueWithUndefined]),
    )

    // Then
    expect(standaloneResult).not.toBeNull()
    expect(standaloneResult?.daysAgo).toBe(1)
    expect(issueResult).not.toBeNull()
    expect(issueResult?.issueTitle).toBe('Leg issue')
  })

  it('should_breakTiesByNewestDateThenUpdatedAt_when_multipleEntriesFire', () => {
    // Given
    const card = exerciseCard()
    const entryOldDate = entry('2026-09-25', {
      updatedAt: '2026-09-25T12:00:00Z',
    })
    const entryNewDateEarlier = entry('2026-09-26', {
      updatedAt: '2026-09-26T08:00:00Z',
    })
    const entryNewDateLater = entry('2026-09-26', {
      updatedAt: '2026-09-26T16:00:00Z',
    })

    // When
    const mixedEntries = [entryOldDate, entryNewDateEarlier, entryNewDateLater]
    const reminder = reminderFor(
      card,
      context(mixedEntries, []),
    )

    // Then
    expect(reminder).not.toBeNull()
    expect(reminder?.entry.id).toBe(entryNewDateLater.id)
    expect(reminder?.daysAgo).toBe(1)
    expect(reminder?.otherCount).toBe(2)
  })

  it('should_returnNull_when_noEntriesConcernExercise', () => {
    // Given
    const card = exerciseCard()

    // When
    const emptyResult = reminderFor(card, context([], []))
    const otherCardEntries = [
      entry('2026-09-26', { relatedExerciseId: '018f0000-0000-7000-8000-999999999999' }),
    ]
    const unrelatedResult = reminderFor(
      card,
      context(otherCardEntries, []),
    )

    // Then
    expect(emptyResult).toBeNull()
    expect(unrelatedResult).toBeNull()
  })

  it('should_countOtherFiringEntriesAccurately_when_someEntriesDoNotFire', () => {
    // Given
    const card = exerciseCard()
    const firing1 = entry('2026-09-27')
    const firing2 = entry('2026-09-26')
    const tooOld = entry('2026-09-13')
    const future = entry('2026-09-28')

    // When
    const allEntries = [firing1, firing2, tooOld, future]
    const reminder = reminderFor(
      card,
      context(allEntries, []),
    )

    // Then
    expect(reminder).not.toBeNull()
    expect(reminder?.entry.id).toBe(firing1.id)
    expect(reminder?.otherCount).toBe(1)
    expect(reminder?.daysAgo).toBe(0)
  })
})

describe('contract/symptom-reminder.json', () => {
  const cases = JSON.parse(readFileSync(
    join(import.meta.dirname, '../../../../contract/symptom-reminder.json'), 'utf8',
  )) as {
    reminderFor: { name: string; exercise: object; entries: SymptomEntryRow[]; issues: SymptomIssueRow[]; sessionId: string; performedOn: string; expected: { entryId: string; issueTitle: string | null; otherCount: number; daysAgo: number } | null }[]
    formatReminderNote: { name: string; reminder: Reminder; expected: string }[]
  }

  it.each(cases.reminderFor)('reminderFor: $name', ({ exercise, entries, issues, sessionId, performedOn, expected }) => {
    // When
    const found = reminderFor(exercise as SessionExerciseDraft, { entries, issues, sessionId, performedOn })

    // Then
    expect(found == null ? null : {
      entryId: found.entry.id, issueTitle: found.issueTitle, otherCount: found.otherCount, daysAgo: found.daysAgo,
    }).toEqual(expected)
  })

  it.each(cases.formatReminderNote)('formatReminderNote: $name', ({ reminder, expected }) => {
    // When / Then
    expect(formatReminderNote(reminder)).toBe(expected)
  })
})
