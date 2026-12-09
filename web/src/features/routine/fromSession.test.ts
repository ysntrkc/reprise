import { describe, expect, it } from 'vitest'
import { readFileSync } from 'node:fs'
import {
  composeFromSession,
  defaultRoutineName,
  isJavaWhitespace,
  routineFromSession,
  type SessionRowData,
} from './fromSession'

import { fileURLToPath } from 'node:url'

const fixtureUrl = new URL(
  '../../../../contract/routine-from-session.json',
  import.meta.url,
)
const fixturePath =
  fixtureUrl.protocol === 'file:'
    ? fileURLToPath(fixtureUrl)
    : fixtureUrl.pathname.replace(/^\/@fs/, '')
const fixture = JSON.parse(readFileSync(fixturePath, 'utf-8')) as {
  cases: Array<{
    name: string
    session: SessionRowData
    explicitName: string | null
    expected: Record<string, unknown>
  }>
}

function dropNullsAndUndefined(obj: unknown): unknown {
  if (obj === null || obj === undefined) return undefined
  if (Array.isArray(obj)) {
    return obj.map(dropNullsAndUndefined)
  }
  if (typeof obj === 'object') {
    const result: Record<string, unknown> = {}
    for (const [key, value] of Object.entries(obj)) {
      if (value != null) {
        result[key] = dropNullsAndUndefined(value)
      }
    }
    return result
  }
  return obj
}

const cases = fixture.cases.map((c) => [c.name, c] as const)

describe('composeFromSession contract parity', () => {
  it.each(cases)('should_matchTheServerFactory_for_%s', (_name, c) => {
    // Given: a shared fixture case derived from RoutineDraftFactory
    // When
    const composed = composeFromSession(c.session, c.explicitName)

    // Then: normalised keys match expected factory output
    expect(dropNullsAndUndefined(composed)).toEqual(dropNullsAndUndefined(c.expected))

    // And: targetDurationSeconds, targetWeightKg, and description are null/absent
    expect(composed.description).toBeUndefined()
    for (const ex of composed.exercises) {
      expect(ex.targetDurationSeconds).toBeUndefined()
      expect(ex.targetWeightKg).toBeUndefined()
      expect(ex.targetSetWeightsKg).toBeUndefined()
    }
  })
})

describe('null-omission safety', () => {
  it('should_composeTheSameRoutine_when_nullFieldsAreOmitted', () => {
    // Given: a session with explicit nulls vs one with omitted fields
    const sessionWithNulls: SessionRowData = {
      id: '01a00000-0000-7000-8000-000000000001',
      performedOn: '2026-10-10',
      placeId: null,
      note: null,
      status: 'COMPLETED',
      version: 1,
      exercises: [
        {
          id: '01a00000-0000-7000-8000-000000000101',
          exerciseId: '01a00000-0000-7000-8000-000000000e01',
          customName: null,
          orderIndex: 0,
          kind: 'STRENGTH',
          supersetGroup: null,
          bodyweight: false,
          note: null,
          sets: [
            {
              id: '01a00000-0000-7000-8000-000000001001',
              setIndex: 0,
              setType: 'WORKING',
              reps: 10,
              repsLabel: null,
              weightKg: null,
              restSeconds: null,
              durationSeconds: null,
              completed: true,
            },
          ],
        },
      ],
    }

    const sessionWithOmitted: SessionRowData = {
      id: '01a00000-0000-7000-8000-000000000001',
      performedOn: '2026-10-10',
      status: 'COMPLETED',
      version: 1,
      exercises: [
        {
          id: '01a00000-0000-7000-8000-000000000101',
          exerciseId: '01a00000-0000-7000-8000-000000000e01',
          orderIndex: 0,
          kind: 'STRENGTH',
          bodyweight: false,
          sets: [
            {
              id: '01a00000-0000-7000-8000-000000001001',
              setIndex: 0,
              setType: 'WORKING',
              reps: 10,
              completed: true,
            },
          ],
        },
      ],
    }

    // When
    const composedWithNulls = composeFromSession(sessionWithNulls, null)
    const composedWithOmitted = composeFromSession(sessionWithOmitted, null)

    // Then
    expect(composedWithNulls).toEqual(composedWithOmitted)
  })
})

describe('routineFromSession normalisation', () => {
  it('should_renumberDenselyAndMintFreshIds_when_normalised', () => {
    // Given: a session with exercises whose orderIndex are 2, 0, 1
    const session: SessionRowData = {
      id: '01a00000-0000-7000-8000-000000000001',
      performedOn: '2026-10-10',
      status: 'COMPLETED',
      version: 1,
      exercises: [
        {
          id: '01a00000-0000-7000-8000-000000000101',
          exerciseId: '01a00000-0000-7000-8000-000000000e01',
          customName: 'Second',
          orderIndex: 2,
          kind: 'STRENGTH',
          bodyweight: false,
          sets: [],
        },
        {
          id: '01a00000-0000-7000-8000-000000000102',
          exerciseId: '01a00000-0000-7000-8000-000000000e02',
          customName: 'Zeroth',
          orderIndex: 0,
          kind: 'STRENGTH',
          bodyweight: false,
          sets: [],
        },
        {
          id: '01a00000-0000-7000-8000-000000000103',
          exerciseId: '01a00000-0000-7000-8000-000000000e03',
          customName: 'First',
          orderIndex: 1,
          kind: 'STRENGTH',
          bodyweight: false,
          sets: [],
        },
      ],
    }

    // When
    const routine = routineFromSession(session, 'Renumbered Routine')

    // Then: sorted stably by original orderIndex, then dense 0..n-1
    expect(routine.exercises).toHaveLength(3)
    expect(routine.exercises.map((e) => e.customName)).toEqual(['Zeroth', 'First', 'Second'])
    expect(routine.exercises.map((e) => e.orderIndex)).toEqual([0, 1, 2])

    // And: distinct fresh uuidv7 ids
    const uuidv7Regex = /^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/
    for (const ex of routine.exercises) {
      expect(ex.id).toMatch(uuidv7Regex)
    }
    const idSet = new Set(routine.exercises.map((e) => e.id))
    expect(idSet.size).toBe(3)
  })

  it('should_clearASingletonSupersetGroup_when_normalised', () => {
    // Given: a session where one entry has a singleton superset key and two entries share another
    const session: SessionRowData = {
      id: '01a00000-0000-7000-8000-000000000001',
      performedOn: '2026-10-10',
      status: 'COMPLETED',
      version: 1,
      exercises: [
        {
          id: '01a00000-0000-7000-8000-000000000101',
          exerciseId: '01a00000-0000-7000-8000-000000000e01',
          orderIndex: 0,
          kind: 'STRENGTH',
          supersetGroup: '01a00000-0000-7000-8000-00000000cc01',
          bodyweight: false,
          sets: [],
        },
        {
          id: '01a00000-0000-7000-8000-000000000102',
          exerciseId: '01a00000-0000-7000-8000-000000000e02',
          orderIndex: 1,
          kind: 'STRENGTH',
          supersetGroup: '01a00000-0000-7000-8000-00000000cc02',
          bodyweight: false,
          sets: [],
        },
        {
          id: '01a00000-0000-7000-8000-000000000103',
          exerciseId: '01a00000-0000-7000-8000-000000000e03',
          orderIndex: 2,
          kind: 'STRENGTH',
          supersetGroup: '01a00000-0000-7000-8000-00000000cc02',
          bodyweight: false,
          sets: [],
        },
      ],
    }

    // When
    const routine = routineFromSession(session, 'Supersets Routine')

    // Then: singleton group is cleared to null, while adjacent pair is kept
    expect(routine.exercises[0]?.supersetGroup).toBeNull()
    expect(routine.exercises[1]?.supersetGroup).toBe('01a00000-0000-7000-8000-00000000cc02')
    expect(routine.exercises[2]?.supersetGroup).toBe('01a00000-0000-7000-8000-00000000cc02')
  })
})

describe('defaultRoutineName and isJavaWhitespace', () => {
  it('should_nameFromTheTrimmedNoteCutTo120_when_noNameIsGiven', () => {
    // Given
    const note = '  ' + 'x'.repeat(150) + '  '
    const session: SessionRowData = { performedOn: '2026-10-10', note }

    // When
    const name = defaultRoutineName(session)

    // Then
    expect(name).toBe('x'.repeat(120))
  })

  it('should_fallbackToSessionDate_when_noteIsBlank', () => {
    // Given
    const session: SessionRowData = { performedOn: '2026-10-10', note: ' \t\n\r ' }

    // When
    const name = defaultRoutineName(session)

    // Then
    expect(name).toBe('Session of 2026-10-10')
  })

  it('should_classifyJavaWhitespaceCorrectly', () => {
    // Space separators
    expect(isJavaWhitespace(0x0020)).toBe(true)
    expect(isJavaWhitespace(0x1680)).toBe(true)
    expect(isJavaWhitespace(0x2000)).toBe(true)
    expect(isJavaWhitespace(0x2006)).toBe(true)
    expect(isJavaWhitespace(0x2008)).toBe(true)
    expect(isJavaWhitespace(0x200a)).toBe(true)
    expect(isJavaWhitespace(0x2028)).toBe(true)
    expect(isJavaWhitespace(0x2029)).toBe(true)
    expect(isJavaWhitespace(0x205f)).toBe(true)
    expect(isJavaWhitespace(0x3000)).toBe(true)

    // Non-breaking spaces are NOT whitespace in Java
    expect(isJavaWhitespace(0x00a0)).toBe(false)
    expect(isJavaWhitespace(0x2007)).toBe(false)
    expect(isJavaWhitespace(0x202f)).toBe(false)
    expect(isJavaWhitespace(0xfeff)).toBe(false)

    // Controls
    expect(isJavaWhitespace(0x0009)).toBe(true)
    expect(isJavaWhitespace(0x000a)).toBe(true)
    expect(isJavaWhitespace(0x000b)).toBe(true)
    expect(isJavaWhitespace(0x000c)).toBe(true)
    expect(isJavaWhitespace(0x000d)).toBe(true)
    expect(isJavaWhitespace(0x001c)).toBe(true)
    expect(isJavaWhitespace(0x001d)).toBe(true)
    expect(isJavaWhitespace(0x001e)).toBe(true)
    expect(isJavaWhitespace(0x001f)).toBe(true)

    // Standard non-whitespace
    expect(isJavaWhitespace('A'.charCodeAt(0))).toBe(false)
  })
})
