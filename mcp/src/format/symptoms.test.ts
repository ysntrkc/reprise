import { describe, expect, it } from 'vitest'
import { formatSymptomEntry, formatSymptoms } from './symptoms.js'

const KNEE = '0199a1b2-c3d4-7000-8000-00000000000a'
const OLD = '0199a1b2-c3d4-7000-8000-00000000000b'

describe('formatSymptomEntry', () => {
  it('should_printNoUndefinedOrEmptyBrackets_when_theServerOmittedEveryOptionalField', () => {
    // Given / When
    const line = formatSymptomEntry({ id: 'e1', occurredOn: '2026-10-03', bodyRegion: 'KNEE_LEFT', severity: 0 }, new Map())
    // Then
    expect(line).toBe('2026-10-03 KNEE_LEFT severity 0 (id e1)')
  })

  it('should_nameTheIssueOrFallBackToItsId_when_linked', () => {
    // Given
    const titles = new Map([[KNEE, 'Left knee']])
    // When / Then
    expect(formatSymptomEntry({ id: 'e1', occurredOn: '2026-10-03', bodyRegion: 'KNEE_LEFT', severity: 4, description: 'ache', issueId: KNEE }, titles))
      .toBe('2026-10-03 KNEE_LEFT severity 4 — ache [issue: Left knee] (id e1)')
    expect(formatSymptomEntry({ id: 'e2', occurredOn: '2026-10-03', bodyRegion: 'KNEE_LEFT', severity: 4, issueId: OLD }, titles))
      .toBe(`2026-10-03 KNEE_LEFT severity 4 [issue id ${OLD}] (id e2)`)
  })

  it('should_showExerciseAndSessionLinks_when_present', () => {
    // Given / When
    const line = formatSymptomEntry(
      { id: 'e1', occurredOn: '2026-10-03', bodyRegion: 'HIP_LEFT', severity: 2, customExerciseName: 'Sled push', relatedSessionId: 's1' },
      new Map(),
    )
    // Then
    expect(line).toBe('2026-10-03 HIP_LEFT severity 2 [exercise: Sled push] [session id s1] (id e1)')
  })
})

describe('formatSymptoms', () => {
  const issues = { items: [{ id: KNEE, title: 'Left knee', bodyRegion: 'KNEE_LEFT', openedOn: '2026-09-20' }, { id: OLD, title: 'Old wrist', openedOn: '2026-01-01', resolvedOn: '2026-02-01' }], hasMore: false }

  it('should_listEntriesThenOnlyOpenIssues_when_thereIsOnePage', () => {
    // Given
    const entries = { items: [{ id: 'e1', occurredOn: '2026-10-03', bodyRegion: 'KNEE_LEFT', severity: 4, issueId: KNEE }], hasMore: false }
    // When
    const text = formatSymptoms(entries, issues, '2026-09-05', undefined)
    // Then
    expect(text).toBe([
      'Symptoms from 2026-09-05 to the latest entry (1 shown)',
      '2026-10-03 KNEE_LEFT severity 4 [issue: Left knee] (id e1)',
      'Open issues:',
      `- Left knee (id ${KNEE}), KNEE_LEFT, open since 2026-09-20`,
    ].join('\n'))
  })

  it('should_sayNoEntriesAndNoOpenIssues_when_bothAreEmpty', () => {
    // Given / When
    const text = formatSymptoms({ items: [], hasMore: false }, { items: [], hasMore: false }, '2026-09-05', '2026-10-04')
    // Then
    expect(text).toBe(['Symptoms from 2026-09-05 to 2026-10-04 (0 shown)', 'No symptom entries in this range.', 'Open issues: none.'].join('\n'))
  })

  it('should_repeatTheRangeInTheContinuation_and_noteTruncatedIssues_when_moreExist', () => {
    // Given
    const entries = { items: [{ id: 'e1', occurredOn: '2026-10-03', bodyRegion: 'KNEE_LEFT', severity: 4 }], nextCursor: 'abc', hasMore: true }
    // When
    const text = formatSymptoms(entries, { ...issues, hasMore: true }, '2026-09-05', undefined)
    // Then
    expect(text).toContain('More entries: call list_symptoms again with from "2026-09-05" and cursor "abc".')
    expect(text).toContain('Only the first 200 issues were read; an entry linked to a later one shows its issue id.')
  })

  it('should_printAnIssueWithoutARegion_when_theServerOmittedIt', () => {
    // Given / When
    const text = formatSymptoms({ items: [], hasMore: false }, { items: [{ id: KNEE, title: 'General', openedOn: '2026-09-20' }], hasMore: false }, undefined, undefined)
    // Then
    expect(text).toContain(`- General (id ${KNEE}), open since 2026-09-20`)
    expect(text).toContain('Symptoms from the first entry to the latest entry (0 shown)')
  })

  it('should_includeFiltersInHeaderContinuationAndNoteUnfilteredIssues_when_filtersAreActive', () => {
    // Given
    const entries = {
      items: [
        { id: 'e1', occurredOn: '2026-10-03', bodyRegion: 'KNEE_LEFT', severity: 5 },
        { id: 'e2', occurredOn: '2026-10-02', bodyRegion: 'KNEE_LEFT', severity: 7 },
      ],
      nextCursor: 'c1',
      hasMore: true,
    }
    // When
    const text = formatSymptoms(entries, issues, '2026-09-05', undefined, { bodyRegion: 'KNEE_LEFT', minSeverity: 5 })
    // Then
    expect(text).toContain('Symptoms from 2026-09-05 to the latest entry, KNEE_LEFT, severity 5 or more (2 shown)')
    expect(text).toContain('More entries: call list_symptoms again with from "2026-09-05" and bodyRegion "KNEE_LEFT" and minSeverity 5 and cursor "c1".')
    expect(text).toContain('Open issues are not filtered.')
  })

  it('should_notAppendFilterNote_when_noFiltersAreActive', () => {
    // Given
    const entries = { items: [{ id: 'e1', occurredOn: '2026-10-03', bodyRegion: 'KNEE_LEFT', severity: 5 }], hasMore: false }
    // When
    const text = formatSymptoms(entries, issues, '2026-09-05', undefined, {})
    // Then
    expect(text).not.toContain('Open issues are not filtered.')
    expect(text).toContain('Symptoms from 2026-09-05 to the latest entry (1 shown)')
  })
})
