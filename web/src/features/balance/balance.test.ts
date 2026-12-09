import { describe, expect, it } from 'vitest'
import type { MirroredRow } from '../../db/schema'
import { computeBalance } from './balance'

const TODAY = { year: 2026, month: 9, day: 29 }
const BENCH = '018f0000-0000-7000-8000-0000000000b1'
const ROW = '018f0000-0000-7000-8000-0000000000b2'
const PLANK = '018f0000-0000-7000-8000-0000000000b3'
const RUN = '018f0000-0000-7000-8000-0000000000b4'
const BARE = '018f0000-0000-7000-8000-0000000000b5'

let seq = 0
const mirrored = (data: Record<string, unknown>, deletedAt: string | null = null): MirroredRow => ({
  id: `018f0000-0000-7000-8000-${String(++seq).padStart(12, '0')}`,
  version: 1, updatedAt: '', deletedAt, clientUpdatedAt: null, data,
})
const exerciseRow = (id: string, primaryMuscles: string[], secondaryMuscles: string[] = [], deletedAt: string | null = null): MirroredRow =>
  ({ ...mirrored({ primaryMuscles, secondaryMuscles }, deletedAt), id })
const catalogue = (...rows: MirroredRow[]) => new Map(rows.map((r) => [r.id, r]))
const standard = catalogue(
  exerciseRow(BENCH, ['chest'], ['shoulders', 'triceps']),
  exerciseRow(ROW, ['middle back'], ['biceps', 'lats']),
  exerciseRow(PLANK, ['abdominals']),
  exerciseRow(RUN, ['quadriceps'], ['calves']),
  exerciseRow(BARE, [], []),
)
const set = (extra: Record<string, unknown> = {}) => ({ setType: 'WORKING', completed: true, ...extra })
const session = (performedOn: string, exercises: unknown[], extra: Record<string, unknown> = {}, deletedAt: string | null = null) =>
  mirrored({ status: 'COMPLETED', performedOn, exercises, ...extra }, deletedAt)
const entry = (exerciseId: string | undefined, sets: unknown[], extra: Record<string, unknown> = {}) =>
  ({ exerciseId, kind: 'STRENGTH', sets, ...extra })
const sets = (balance: ReturnType<typeof computeBalance>, muscle: string) =>
  balance.ranked.find((r) => r.muscle === muscle)?.setsPerWeek

describe('computeBalance', () => {
  it('should_weightPrimaryOneAndSecondaryHalf_when_setsAreCounted', () => {
    // Given three working bench sets
    const sessions = [session('2026-09-28', [entry(BENCH, [set(), set(), set()])])]
    // When
    const b = computeBalance(sessions, standard, TODAY, 7)
    // Then
    expect(sets(b, 'chest')).toBe(3)
    expect(sets(b, 'shoulders')).toBe(1.5)
    expect(sets(b, 'triceps')).toBe(1.5)
  })

  it('should_countPrimaryOnce_when_aMuscleIsInBothLists', () => {
    // Given
    const both = catalogue(exerciseRow(BENCH, ['chest'], ['chest', 'triceps']))
    // When
    const b = computeBalance([session('2026-09-29', [entry(BENCH, [set()])])], both, TODAY, 7)
    // Then
    expect(sets(b, 'chest')).toBe(1)
  })

  it('should_countWorkingDropAndFailure_when_warmUpsAreExcluded', () => {
    // Given
    const s = [set({ setType: 'WARMUP' }), set({ setType: 'WORKING' }), set({ setType: 'DROP' }), set({ setType: 'FAILURE' })]
    // When
    const b = computeBalance([session('2026-09-29', [entry(PLANK, s)])], standard, TODAY, 7)
    // Then
    expect(sets(b, 'abdominals')).toBe(3)
  })

  it('should_countTheSet_when_setTypeAndCompletedAreAbsent', () => {
    // Given server-omitted fields arrive as undefined, never null
    const s = [{ setType: undefined, completed: undefined }, {}]
    // When
    const b = computeBalance([session('2026-09-29', [entry(PLANK, s)])], standard, TODAY, 7)
    // Then
    expect(sets(b, 'abdominals')).toBe(2)
  })

  it('should_skipTheSet_when_completedIsFalse', () => {
    // Given / When
    const b = computeBalance([session('2026-09-29', [entry(PLANK, [set({ completed: false }), set()])])], standard, TODAY, 7)
    // Then
    expect(sets(b, 'abdominals')).toBe(1)
  })

  it('should_excludeCardio_when_holdAndAbsentKindCount', () => {
    // Given
    const sessions = [session('2026-09-29', [
      entry(RUN, [set()], { kind: 'CARDIO' }),
      entry(PLANK, [set()], { kind: 'HOLD' }),
      entry(BENCH, [set()], { kind: undefined }),
    ])]
    // When
    const b = computeBalance(sessions, standard, TODAY, 7)
    // Then
    expect(sets(b, 'quadriceps')).toBeUndefined()
    expect(sets(b, 'abdominals')).toBe(1)
    expect(sets(b, 'chest')).toBe(1)
  })

  it('should_skipDraftAndTombstonedSessions_when_counting', () => {
    // Given
    const sessions = [
      session('2026-09-29', [entry(BENCH, [set()])], { status: 'DRAFT', completedAt: '2026-09-29T10:00:00Z' }),
      session('2026-09-29', [entry(BENCH, [set()])], {}, '2026-09-29T11:00:00Z'),
    ]
    // When
    const b = computeBalance(sessions, standard, TODAY, 7)
    // Then
    expect(b.ranked).toEqual([])
    expect(b.sessionsCounted).toBe(0)
  })

  it('should_includeOffsetsZeroToSix_when_theWindowIsSevenDays', () => {
    // Given sessions today, 6 days ago, 7 days ago and tomorrow
    const sessions = ['2026-09-29', '2026-09-23', '2026-09-22', '2026-09-30'].map((d) => session(d, [entry(PLANK, [set()])]))
    // When
    const b = computeBalance(sessions, standard, TODAY, 7)
    // Then
    expect(sets(b, 'abdominals')).toBe(2)
    expect(b.sessionsCounted).toBe(2)
  })

  it('should_includeOffsetTwentySevenAndDivideByFour_when_theWindowIsTwentyEightDays', () => {
    // Given offset 27 (2026-09-02) counts, offset 28 (2026-09-01) does not
    const sessions = ['2026-09-29', '2026-09-02', '2026-09-01'].map((d) => session(d, [entry(PLANK, [set(), set()])]))
    // When
    const b = computeBalance(sessions, standard, TODAY, 28)
    // Then 4 sets over four weeks
    expect(sets(b, 'abdominals')).toBe(1)
    expect(b.sessionsCounted).toBe(2)
  })

  it('should_countUnattributedSets_when_noExerciseIdOrMissingRowOrNoMuscles', () => {
    // Given
    const sessions = [session('2026-09-29', [
      { customName: 'Sled push', kind: 'STRENGTH', sets: [set()] },
      entry('018f0000-0000-7000-8000-0000000000ff', [set(), set()]),
      entry(BARE, [set(), set(), set()]),
    ])]
    // When
    const b = computeBalance(sessions, standard, TODAY, 7)
    // Then
    expect(b.unattributedSetsPerWeek).toBe(6)
    expect(b.ranked).toEqual([])
  })

  it('should_rankButNeverListAsNotTrained_when_aMuscleIsNonCanonical', () => {
    // Given
    const custom = catalogue(exerciseRow(BENCH, ['rotator cuff']))
    // When
    const b = computeBalance([session('2026-09-29', [entry(BENCH, [set()])])], custom, TODAY, 7)
    // Then
    expect(sets(b, 'rotator cuff')).toBe(1)
    expect(b.notTrained).not.toContain('rotator cuff')
    expect(b.notTrained).toHaveLength(17)
  })

  it('should_listExactlyTheZeroCanonicalMuscles_when_someAreTrained', () => {
    // Given bench trains chest, shoulders, triceps
    const b = computeBalance([session('2026-09-29', [entry(BENCH, [set()])])], standard, TODAY, 7)
    // Then
    expect(b.notTrained).toHaveLength(14)
    expect(b.notTrained).not.toContain('chest')
    expect(b.notTrained).toContain('middle back')
  })

  it('should_notDoubleTheSet_when_perSideIsTrue', () => {
    // Given / When
    const b = computeBalance([session('2026-09-29', [entry(BENCH, [set({ perSide: true })])])], standard, TODAY, 7)
    // Then
    expect(sets(b, 'chest')).toBe(1)
  })

  it('should_skipTheRow_when_theSessionIsMalformed', () => {
    // Given
    const sessions = [
      mirrored({ status: 'COMPLETED', performedOn: '2026-02-30', exercises: [entry(BENCH, [set()])] }),
      mirrored({ status: 'COMPLETED' }),
      mirrored({ status: 'COMPLETED', performedOn: '2026-09-29', exercises: 'nope' }),
      session('2026-09-29', [entry(PLANK, [set()])]),
    ]
    // When
    const b = computeBalance(sessions, standard, TODAY, 7)
    // Then
    expect(sets(b, 'abdominals')).toBe(1)
    expect(sets(b, 'chest')).toBeUndefined()
  })

  it('should_skipDeletedEntriesAndSets_when_thePayloadCarriesDeletedAt', () => {
    // Given
    const sessions = [session('2026-09-29', [
      entry(BENCH, [set()], { deletedAt: '2026-09-29T10:00:00Z' }),
      entry(PLANK, [set({ deletedAt: '2026-09-29T10:00:00Z' }), set()]),
    ])]
    // When
    const b = computeBalance(sessions, standard, TODAY, 7)
    // Then
    expect(sets(b, 'chest')).toBeUndefined()
    expect(sets(b, 'abdominals')).toBe(1)
  })

  it('should_rankByVolumeThenName_when_listing', () => {
    // Given row: middle back 1, biceps 0.5, lats 0.5; plank: abdominals 2
    const sessions = [session('2026-09-29', [entry(ROW, [set()]), entry(PLANK, [set(), set()])])]
    // When
    const b = computeBalance(sessions, standard, TODAY, 7)
    // Then
    expect(b.ranked.map((r) => r.muscle)).toEqual(['abdominals', 'middle back', 'biceps', 'lats'])
  })

  it('should_mergeMuscleNames_when_caseOrSpacingDiffers', () => {
    // Given a custom exercise wrote its muscle by hand
    const mixed = catalogue(exerciseRow(BENCH, ['Chest ']), exerciseRow(PLANK, ['chest']))
    // When
    const b = computeBalance([session('2026-09-29', [entry(BENCH, [set()]), entry(PLANK, [set()])])], mixed, TODAY, 7)
    // Then
    expect(b.ranked).toEqual([{ muscle: 'chest', setsPerWeek: 2 }])
  })

  it('should_countEachEntry_when_anExerciseRepeatsInOneSession', () => {
    // Given
    const b = computeBalance([session('2026-09-29', [entry(PLANK, [set()]), entry(PLANK, [set(), set()])])], standard, TODAY, 7)
    // Then
    expect(sets(b, 'abdominals')).toBe(3)
  })

  it('should_attributeSets_when_exerciseRowIsTombstonedButMirrored', () => {
    // Given
    const gone = catalogue(exerciseRow(BENCH, ['chest'], [], '2026-09-01T00:00:00Z'))
    // When
    const b = computeBalance([session('2026-09-29', [entry(BENCH, [set()])])], gone, TODAY, 7)
    // Then
    expect(sets(b, 'chest')).toBe(1)
    expect(b.unattributedSetsPerWeek).toBe(0)
  })

  it('should_countTheSessionButNoSets_when_itHasOnlyWarmUps', () => {
    // Given
    const b = computeBalance([session('2026-09-29', [entry(BENCH, [set({ setType: 'WARMUP' })])])], standard, TODAY, 7)
    // Then
    expect(b.sessionsCounted).toBe(1)
    expect(b.ranked).toEqual([])
  })
})
