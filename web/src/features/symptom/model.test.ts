import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { components } from '../../api/types'
import { BODY_REGIONS, regionLabel } from './regions'
import {
  symptomEntryInput,
  symptomIssueInput,
  type SymptomEntryRow,
  type SymptomIssueRow,
} from './model'

type Schemas = components['schemas']
type SameKeys<A, B> = [Exclude<keyof A, keyof B>, Exclude<keyof B, keyof A>] extends [
  never,
  never,
]
  ? true
  : false

const entry = {
  occurredOn: '2026-09-23',
  bodyRegion: 'KNEE_LEFT',
  severity: 0,
}

describe('symptom contract', () => {
  it('should_nameExactlyTheGeneratedPayloadKeys_when_modelsAreChecked', () => {
    // Given / When: the compile-time comparison binds both client rows to E1's OpenAPI output.
    const entryKeys: SameKeys<SymptomEntryRow, Schemas['SymptomEntryPayload']> = true
    const issueKeys: SameKeys<SymptomIssueRow, Schemas['SymptomIssuePayload']> = true

    // Then
    expect([entryKeys, issueKeys]).toEqual([true, true])
  })

  it('should_keepUnknownPulledRegionsReadable_when_labelled', () => {
    // Given / When / Then
    expect(regionLabel('NEW_REGION')).toBe('NEW_REGION')
    expect(regionLabel('KNEE_LEFT')).toBe('Left knee')
    expect(BODY_REGIONS).toHaveLength(29)
  })

  it('should_acceptZeroSeverity_when_entryIsValid', () => {
    // Given / When / Then
    expect(symptomEntryInput.parse(entry).severity).toBe(0)
  })

  it('should_rejectFutureAndInvalidDates_when_entryIsWritten', () => {
    // Given
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(new Date('2026-09-23T12:00:00Z'))

    // When / Then
    expect(symptomEntryInput.safeParse({ ...entry, occurredOn: '2026-09-24' }).success)
      .toBe(false)
    expect(symptomEntryInput.safeParse({ ...entry, occurredOn: '2026-02-31' }).success)
      .toBe(false)
    vi.useRealTimers()
  })

  it('should_rejectEveryOutOfRangeOrOversizedEntryField_when_written', () => {
    // Given / When / Then
    expect(symptomEntryInput.safeParse({ ...entry, severity: 11 }).success).toBe(false)
    expect(symptomEntryInput.safeParse({ ...entry, severity: -1 }).success).toBe(false)
    expect(symptomEntryInput.safeParse({ ...entry, bodyRegion: 'UNKNOWN' }).success).toBe(false)
    expect(symptomEntryInput.safeParse({ ...entry, description: 'x'.repeat(2001) }).success)
      .toBe(false)
    expect(symptomEntryInput.safeParse({
      ...entry, customExerciseName: 'x'.repeat(121),
    }).success).toBe(false)
    expect(symptomEntryInput.safeParse({
      ...entry, relatedExerciseId: crypto.randomUUID(), customExerciseName: 'Named movement',
    }).success).toBe(false)
  })

  it('should_validateTitleAndResolutionOrder_when_issueIsWritten', () => {
    // Given
    const issue = { title: 'Left knee', openedOn: '2026-09-23' }

    // When / Then
    expect(symptomIssueInput.safeParse(issue).success).toBe(true)
    expect(symptomIssueInput.safeParse({ ...issue, title: '' }).success).toBe(false)
    // The server refuses a blank title (isBlank), so whitespace alone must fail here too.
    expect(symptomIssueInput.safeParse({ ...issue, title: '   ' }).success).toBe(false)
    expect(symptomIssueInput.safeParse({ ...issue, title: 'x'.repeat(81) }).success).toBe(false)
    expect(symptomIssueInput.safeParse({
      ...issue, bodyRegion: 'UNKNOWN',
    }).success).toBe(false)
    expect(symptomIssueInput.safeParse({
      ...issue, resolvedOn: '2026-09-22',
    }).success).toBe(false)
  })
  it('should_requireIdAndVersionTogether_when_eitherInputIsAnEdit', () => {
    // Given: an edit sends both its id and the version it was based on; a create sends neither.
    const id = '0199a1b2-c3d4-7000-8000-000000000011'
    const issue = { title: 'Left knee', openedOn: '2026-09-23' }

    // When / Then
    expect(symptomEntryInput.safeParse({ ...entry, id, version: 2 }).success).toBe(true)
    expect(symptomEntryInput.safeParse({ ...entry, id }).success).toBe(false)
    expect(symptomEntryInput.safeParse({ ...entry, version: 2 }).success).toBe(false)
    expect(symptomIssueInput.safeParse({ ...issue, id, version: 2 }).success).toBe(true)
    expect(symptomIssueInput.safeParse({ ...issue, id }).success).toBe(false)
    expect(symptomIssueInput.safeParse({ ...issue, version: 2 }).success).toBe(false)
  })
})

describe('symptomEntryInput.occurredOn', () => {
  const originalTz = process.env.TZ
  afterEach(() => {
    process.env.TZ = originalTz
    vi.useRealTimers()
  })

  it('should_acceptTheDevicesOwnToday_when_itIsPastMidnightEastOfUtc', () => {
    // Given: 01:30 on 24 September in Istanbul is still 23 September in UTC.
    process.env.TZ = 'Europe/Istanbul'
    vi.useFakeTimers()
    vi.setSystemTime(new Date('2026-09-23T22:30:00Z'))
    const base = { bodyRegion: 'KNEE_LEFT', severity: 3 } as const

    // When
    const today = symptomEntryInput.safeParse({ ...base, occurredOn: '2026-09-24' })
    const tomorrow = symptomEntryInput.safeParse({ ...base, occurredOn: '2026-09-25' })

    // Then
    expect(today.success).toBe(true)
    expect(tomorrow.success).toBe(false)
  })
})

describe('contract/symptom-writes.json', () => {
  type Cases = {
    symptomEntryInput: { name: string; today: string; input: unknown; expected: unknown }[]
    symptomIssueInput: { name: string; input: unknown; expected: unknown }[]
  }
  const cases = JSON.parse(readFileSync(
    join(import.meta.dirname, '../../../../contract/symptom-writes.json'), 'utf8',
  )) as Cases

  // The first message per top-level field: what the form shows under each control.
  const outcome = (result: { success: boolean; error?: { issues: { path: PropertyKey[]; message: string }[] } }) => {
    if (result.success) return { valid: true }
    const errors: Record<string, string> = {}
    for (const { path, message } of result.error!.issues) errors[String(path[0])] ??= message
    return { errors }
  }

  afterEach(() => {
    vi.useRealTimers()
  })

  it.each(cases.symptomEntryInput)('symptomEntryInput: $name', ({ today, input, expected }) => {
    // Given: the device's local noon on the case's today, so every timezone reads the same date.
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(new Date(`${today}T12:00:00`))

    // When / Then
    expect(outcome(symptomEntryInput.safeParse(input))).toStrictEqual(expected)
  })

  it.each(cases.symptomIssueInput)('symptomIssueInput: $name', ({ input, expected }) => {
    // When / Then
    expect(outcome(symptomIssueInput.safeParse(input))).toStrictEqual(expected)
  })
})
