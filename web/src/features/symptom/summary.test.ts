import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'
import type { components } from '../../api/types'
import { formatIsoDay } from '../stats/dates'
import { regionLabel } from './regions'
import { summariseIssue, summariseSymptom } from './summary'

const symptom = {
  id: '018f0000-0000-7000-8000-000000000001',
  occurredOn: '2026-09-23',
  bodyRegion: 'SHOULDER_LEFT',
  severity: 4,
  description: 'Sharp on pressing\nPrivate second line',
} satisfies components['schemas']['SymptomEntryPayload']

const issue = {
  id: '018f0000-0000-7000-8000-000000000002',
  title: 'Shoulder recovery',
  bodyRegion: 'SHOULDER_LEFT',
  openedOn: '2026-09-23',
} satisfies components['schemas']['SymptomIssuePayload']

describe('symptom conflict summaries', () => {
  it('should_showOnlyDateRegionSeverityAndFirstDescriptionLine_when_aSymptomConflicts', () => {
    // Given/When
    const summary = summariseSymptom(symptom)

    // Then
    // Compared through formatIsoDay: ICU spells September 'Sep' or 'Sept' depending on the runtime.
    expect(summary).toContain(formatIsoDay('2026-09-23'))
    expect(summary).toContain('Left shoulder')
    expect(summary).toContain('4/10')
    expect(summary).toContain('Sharp on pressing')
    expect(summary).not.toContain('Private second line')
    expect(summary).not.toMatch(/occurredOn|bodyRegion|severity|description/)
  })

  it('should_showTitleRegionAndState_when_anIssueConflicts', () => {
    // Given/When/Then
    expect(summariseIssue(issue)).toContain('Shoulder recovery')
    expect(summariseIssue(issue)).toContain('Open')
    expect(summariseIssue({ ...issue, resolvedOn: '2026-09-24' })).toContain('Resolved')
    expect(summariseIssue(issue)).not.toMatch(/openedOn|bodyRegion|resolvedOn/)
  })

  it('should_showAnUnknownRegionAsRawText_when_aNewerValueIsPulled', () => {
    // Given/When/Then
    expect(summariseSymptom({ ...symptom, bodyRegion: 'NEW_REGION' })).toContain('NEW_REGION')
  })

  it('should_truncateFirstDescriptionLineTo80Characters_when_firstLineHas100Characters', () => {
    // Given
    const first80 = 'x'.repeat(80)
    const extra20 = 'z'.repeat(20)
    const longDescription = first80 + extra20

    // When
    const summary = summariseSymptom({ ...symptom, description: longDescription })

    // Then
    expect(summary).toContain(first80)
    expect(summary).not.toContain(extra20)
    expect(summary).not.toContain('z')
  })

  it('should_truncateTitleTo80Characters_when_titleHas100Characters', () => {
    // Given
    const first80 = 'x'.repeat(80)
    const extra20 = 'z'.repeat(20)
    const longTitle = first80 + extra20

    // When
    const summary = summariseIssue({ ...issue, title: longTitle })

    // Then
    expect(summary).toContain(first80)
    expect(summary).not.toContain(extra20)
    expect(summary).not.toContain('z')
  })

  it('should_returnFallback_when_payloadIsEmpty', () => {
    // Given
    const emptyPayload = {}

    // When
    const summary = summariseSymptom(emptyPayload)

    // Then
    expect(summary).toBe('Symptom details unavailable')
  })
})

describe('contract/symptom-diary.json', () => {
  const cases = JSON.parse(readFileSync(
    join(import.meta.dirname, '../../../../contract/symptom-diary.json'), 'utf8',
  )) as Record<'regionLabel' | 'summariseSymptom' | 'summariseIssue', { name: string; value?: string; payload?: unknown; expected: string }[]>

  it.each(cases.regionLabel)('regionLabel: $name', ({ value, expected }) => {
    // When / Then
    expect(regionLabel(value as string)).toBe(expected)
  })

  it.each(cases.summariseSymptom)('summariseSymptom: $name', ({ payload, expected }) => {
    // When / Then
    expect(summariseSymptom(payload)).toBe(expected)
  })

  it.each(cases.summariseIssue)('summariseIssue: $name', ({ payload, expected }) => {
    // When / Then
    expect(summariseIssue(payload)).toBe(expected)
  })
})
