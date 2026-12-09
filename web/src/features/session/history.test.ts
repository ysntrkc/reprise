import { describe, expect, it } from 'vitest'
import { EMPTY_CRITERIA, filterSessions, toHistory, type HistoryEntry } from './history'
import type { SessionDraft } from './types'
import type { MirroredRow } from '../../db/schema'

const GYM_PLACE_ID = '018f0000-0000-7000-8000-0000000000f3'
const HOME_PLACE_ID = '018f0000-0000-7000-8000-0000000000f4'

const draft = (overrides: Partial<SessionDraft> = {}): SessionDraft => ({
  performedOn: '2026-06-15',
  placeId: GYM_PLACE_ID,
  status: 'COMPLETED',
  startedAt: null,
  completedAt: '2026-06-15T11:00:00Z',
  durationSeconds: null,
  perceivedEffort: null,
  note: null,
  routineId: null,
  exercises: [],
  ...overrides,
})

const entry = (id: string, overrides: Partial<SessionDraft> = {}): HistoryEntry => ({
  id,
  version: 1,
  draft: draft(overrides),
})

const exercise = (overrides: Record<string, unknown> = {}) => ({
  id: '018f0000-0000-7000-8000-00000000e001',
  exerciseId: null,
  customName: 'Squat',
  orderIndex: 0,
  kind: 'STRENGTH' as const,
  bodyweight: false,
  supersetGroup: null,
  targetSets: null,
  targetReps: null,
  targetWeightKg: null,
  targetDurationSeconds: null,
  targetRestSeconds: null,
  note: null,
  sets: [],
  ...overrides,
})

const BENCH_ID = '018f0000-0000-7000-8000-0000000000b1'
const ROUTINE_ID = '018f0000-0000-7000-8000-0000000000a1'

describe('filterSessions', () => {
  it('should_returnEveryEntry_when_noCriterionIsSet', () => {
    // given
    const entries = [entry('a'), entry('b', { performedOn: '2020-01-01' })]

    // when / then: an empty criteria object is "not filtering", not "match nothing"
    expect(filterSessions(entries, EMPTY_CRITERIA).map((e) => e.id)).toEqual(['a', 'b'])
  })

  it('should_excludeEntriesBeforeFrom_when_fromIsSet', () => {
    // given
    const entries = [entry('early', { performedOn: '2026-06-14' }), entry('onBound', { performedOn: '2026-06-15' })]

    // when
    const kept = filterSessions(entries, { ...EMPTY_CRITERIA, from: '2026-06-15' })

    // then: `from` is inclusive
    expect(kept.map((e) => e.id)).toEqual(['onBound'])
  })

  it('should_excludeEntriesAfterTo_when_toIsSet', () => {
    // given
    const entries = [entry('onBound', { performedOn: '2026-06-15' }), entry('late', { performedOn: '2026-06-16' })]

    // when
    const kept = filterSessions(entries, { ...EMPTY_CRITERIA, to: '2026-06-15' })

    // then: `to` is inclusive
    expect(kept.map((e) => e.id)).toEqual(['onBound'])
  })

  it('should_keepOnlyThatDay_when_fromAndToAreTheSameDate', () => {
    // given
    const entries = [
      entry('before', { performedOn: '2026-06-14' }),
      entry('onDay', { performedOn: '2026-06-15' }),
      entry('after', { performedOn: '2026-06-16' }),
    ]

    // when
    const kept = filterSessions(entries, { ...EMPTY_CRITERIA, from: '2026-06-15', to: '2026-06-15' })

    // then
    expect(kept.map((e) => e.id)).toEqual(['onDay'])
  })

  it('should_keepOnlyMatchingPlaces_when_placeIdIsSet', () => {
    // given
    const entries = [entry('gym', { placeId: GYM_PLACE_ID }), entry('home', { placeId: HOME_PLACE_ID })]

    // when
    const kept = filterSessions(entries, { ...EMPTY_CRITERIA, placeId: HOME_PLACE_ID })

    // then
    expect(kept.map((e) => e.id)).toEqual(['home'])
  })

  it('should_notMatchANullPlace_when_placeIdIsSet', () => {
    // given: a session with no place recorded
    const entries = [entry('nowhere', { placeId: null })]

    // when / then: a set criterion never matches an absent value
    expect(filterSessions(entries, { ...EMPTY_CRITERIA, placeId: GYM_PLACE_ID })).toEqual([])
  })

  it('should_keepOnlySessionsFromThatRoutine_when_routineIdIsSet', () => {
    // given
    const entries = [entry('fromRoutine', { routineId: ROUTINE_ID }), entry('freehand', { routineId: null })]

    // when
    const kept = filterSessions(entries, { ...EMPTY_CRITERIA, routineId: ROUTINE_ID })

    // then
    expect(kept.map((e) => e.id)).toEqual(['fromRoutine'])
  })

  it('should_matchByCatalogueId_when_theFilterIsACataloguePick', () => {
    // given
    const entries = [
      entry('hasBench', { exercises: [exercise({ exerciseId: BENCH_ID, customName: null })] }),
      entry('hasSquat', { exercises: [exercise()] }),
    ]

    // when
    const kept = filterSessions(entries, {
      ...EMPTY_CRITERIA,
      exercise: { kind: 'catalogue', exerciseId: BENCH_ID },
    })

    // then
    expect(kept.map((e) => e.id)).toEqual(['hasBench'])
  })

  it('should_matchByNameCaseInsensitively_when_theFilterIsAFreeTextName', () => {
    // given: the case the server cannot do at all — its exerciseId filter is a UUID, so a by-name
    // entry is invisible to it. Spec §3.3.
    const entries = [entry('hasSquat', { exercises: [exercise({ customName: 'Squat' })] })]

    // when
    const kept = filterSessions(entries, {
      ...EMPTY_CRITERIA,
      exercise: { kind: 'custom', customName: 'squat' },
    })

    // then
    expect(kept.map((e) => e.id)).toEqual(['hasSquat'])
  })

  it('should_keepOnlyTheEntryPassingEveryCriterion_when_severalAreSet', () => {
    // given: four foils, each failing exactly one criterion, so a predicate that drops any one
    // dimension still returns a foil and this test fails
    const match = { performedOn: '2026-06-15', placeId: GYM_PLACE_ID, routineId: ROUTINE_ID, exercises: [exercise()] }
    const entries = [
      entry('match', match),
      entry('wrongDate', { ...match, performedOn: '2026-01-01' }),
      entry('wrongPlace', { ...match, placeId: HOME_PLACE_ID }),
      entry('wrongRoutine', { ...match, routineId: null }),
      entry('wrongExercise', { ...match, exercises: [exercise({ customName: 'Deadlift' })] }),
    ]

    // when
    const kept = filterSessions(entries, {
      from: '2026-06-01',
      to: '2026-06-30',
      placeId: GYM_PLACE_ID,
      routineId: ROUTINE_ID,
      exercise: { kind: 'custom', customName: 'Squat' },
    })

    // then
    expect(kept.map((e) => e.id)).toEqual(['match'])
  })

  it('should_excludeADraftThatFailsTheFilter_when_criteriaAreSet', () => {
    // given: spec §3.2.1 — pinning is an ordering rule, not an exemption
    const entries = [entry('oldDraft', { status: 'DRAFT', performedOn: '2020-01-01', completedAt: null })]

    // when / then
    expect(filterSessions(entries, { ...EMPTY_CRITERIA, from: '2026-01-01' })).toEqual([])
  })

  it('should_notMatchACatalogueEntry_when_theFilterIsAFreeTextName', () => {
    // given: a session containing a catalogue-picked exercise (customName is null server-side,
    // undefined once mirrored, normalised to null by safeParseMirroredSession) filtered by a
    // typed name — a real production shape. This is the case that closes the unfalsifiable guard
    // in `matchesExercise`: without `entry.customName !== null`, `.toLowerCase()` on null throws.
    const entries = [entry('hasBench', { exercises: [exercise({ exerciseId: BENCH_ID, customName: null })] })]

    // when
    const kept = filterSessions(entries, {
      ...EMPTY_CRITERIA,
      exercise: { kind: 'custom', customName: 'squat' },
    })

    // then: no crash, and no match — a null name never satisfies a name filter
    expect(kept).toEqual([])
  })
})

const row = (id: string, data: Record<string, unknown>): MirroredRow => ({
  id,
  version: 2,
  updatedAt: '2026-06-15T12:00:00Z',
  deletedAt: null,
  clientUpdatedAt: null,
  data,
})

/** A server payload as `toRow` stores it: omitted nullables, envelope keys present. */
const pulled = (performedOn: string, status = 'COMPLETED') => ({
  id: 'ignored',
  version: 2,
  updatedAt: '2026-06-15T12:00:00Z',
  performedOn,
  status,
  completedAt: status === 'COMPLETED' ? '2026-06-15T11:00:00Z' : undefined,
  exercises: [],
})

describe('toHistory', () => {
  it('should_pinDraftsAboveCompletedSessions_whateverTheirDate', () => {
    // given: the draft is the OLDEST row, so date ordering alone would put it last
    const rows = [row('done', pulled('2026-06-20')), row('draft', pulled('2020-01-01', 'DRAFT'))]

    // when
    const view = toHistory(rows)

    // then: a session in progress is what the user opened the app to reach
    expect(view.entries.map((e) => e.id)).toEqual(['draft', 'done'])
  })

  it('should_orderCompletedSessionsNewestFirst_when_severalExist', () => {
    // given
    const rows = [row('older', pulled('2026-06-01')), row('newer', pulled('2026-06-20'))]

    // when / then
    expect(toHistory(rows).entries.map((e) => e.id)).toEqual(['newer', 'older'])
  })

  it('should_breakTiesByIdDescending_when_twoSessionsShareADate', () => {
    // given: two completed sessions on the same day, so date ordering alone cannot order them
    const rows = [row('aaa', pulled('2026-08-20')), row('bbb', pulled('2026-08-20'))]

    // when / then: a stable order, matching the server's own (performedOn, id) DESC ordering
    expect(toHistory(rows).entries.map((e) => e.id)).toEqual(['bbb', 'aaa'])
  })

  it('should_countAndExcludeARowItCannotRead_when_theMirrorHoldsOne', () => {
    // given: one good row and one that is not a session at all
    const rows = [row('good', pulled('2026-06-15')), row('corrupt', { nonsense: true })]

    // when
    const view = toHistory(rows)

    // then: excluded from the list, and counted — never silently dropped (spec §2.1)
    expect(view.entries.map((e) => e.id)).toEqual(['good'])
    expect(view.unreadable).toBe(1)
  })

  it('should_reportNoneUnreadable_when_everyRowParses', () => {
    // given / when
    const view = toHistory([row('good', pulled('2026-06-15'))])

    // then
    expect(view.unreadable).toBe(0)
  })

  it('should_carryTheEnvelopeVersion_when_projectingARow', () => {
    // given / when: `version` is what a later edit's If-Match must assert, and it lives on the
    // row rather than in the draft
    const view = toHistory([row('good', pulled('2026-06-15'))])

    // then
    expect(view.entries[0]!.version).toBe(2)
  })

  it('should_leaveTheRowsArgumentUnchanged_when_projecting', () => {
    // given: `toHistory` reorders the sessions it returns, so a caller that reuses `rows`
    // afterwards (the mirror's own array, a fixture shared across assertions) must still see it
    // in its original order and with its original elements
    const rows = [row('older', pulled('2026-06-01')), row('newer', pulled('2026-06-20'))]

    // when
    toHistory(rows)

    // then
    expect(rows.map((r) => r.id)).toEqual(['older', 'newer'])
  })
})

describe('sessionTotals', () => {
  it('should_countPositiveStrengthLoad_when_theSetUsesAddedBodyweightLoad', async () => {
    const { sessionTotals } = await import('./history')
    const set = { id: 's', setIndex: 0, setType: 'WORKING' as const, completed: true, reps: 10, weightKg: 50, repsLabel: null, perSide: false, durationSeconds: null, distanceKm: null, rpm: null, rir: null, rpe: null, restSeconds: null, note: null }
    const exercises = [
      exercise({ sets: [set, { ...set, completed: false }, { ...set, weightKg: -5 }, { ...set, reps: 0 }] }),
      exercise({ bodyweight: true, sets: [set] }),
      exercise({ kind: 'CARDIO', sets: [set] }),
    ]
    expect(sessionTotals(draft({ exercises }))).toEqual({ sets: 5, tonnageKg: 1000 })
  })

  it('should_ignoreWarmUpSets_when_countingSetsAndTonnage', async () => {
    const { sessionTotals } = await import('./history')
    const set = { id: 's', setIndex: 0, setType: 'WORKING' as const, completed: true, reps: 10, weightKg: 50, repsLabel: null, perSide: false, durationSeconds: null, distanceKm: null, rpm: null, rir: null, rpe: null, restSeconds: null, note: null }
    const exercises = [exercise({ sets: [{ ...set, setType: 'WARMUP' }, set, { ...set, setType: 'DROP' }] })]
    expect(sessionTotals(draft({ exercises }))).toEqual({ sets: 2, tonnageKg: 1000 })
  })
})

describe('groupByWeek', () => {
  const done = (id: string, performedOn: string, overrides: Partial<SessionDraft> = {}) =>
    entry(id, { performedOn, ...overrides })
  const strength = (weightKg: number, reps: number) =>
    exercise({
      sets: [{ id: 's', setIndex: 0, setType: 'WORKING' as const, completed: true, reps, weightKg, repsLabel: null, perSide: false, durationSeconds: null, distanceKm: null, rpm: null, rir: null, rpe: null, restSeconds: null, note: null }],
    })

  it('should_groupMondayFirstAndLabelThisAndLastWeek_when_todayIsAFriday', async () => {
    const { groupByWeek } = await import('./history')
    // 2026-10-09 is a Friday; its week is Mon 5 Oct - Sun 11 Oct
    const weeks = groupByWeek(
      [done('a', '2026-10-05'), done('b', '2026-10-04'), done('c', '2026-09-27'), done('d', '2026-09-21')],
      '2026-10-09',
    )

    expect(weeks.map((w) => [w.label, w.range, w.entries.map((e) => e.id)])).toEqual([
      ['This week', '5–11 Oct', ['a']],
      ['Last week', '28 Sep–4 Oct', ['b']],
      ['21–27 Sep', '', ['c', 'd']],
    ])
  })

  it('should_sortWeeksNewestFirstAndKeepADraftFirstInItsWeek_when_aDraftIsOld', async () => {
    const { groupByWeek } = await import('./history')
    const weeks = groupByWeek(
      [done('old-draft', '2020-01-01', { status: 'DRAFT' }), done('new', '2026-10-06')],
      '2026-10-09',
    )

    expect(weeks.map((w) => w.entries[0]?.id)).toEqual(['new', 'old-draft'])
  })

  it('should_sumSessionsSetsAndTonnage_when_aWeekHasSessions', async () => {
    const { groupByWeek } = await import('./history')
    const withSets = (kg: number, reps: number) =>
      done('x' + kg, '2026-10-06', { exercises: [strength(kg, reps)] })

    const [week] = groupByWeek([withSets(100, 5), withSets(50, 10)], '2026-10-09')

    expect(week).toMatchObject({ sessions: 2, sets: 2, tonnageKg: 1000 })
  })

  it('should_formatDurationAndStartTime', async () => {
    const { formatDuration } = await import('./history')
    expect(formatDuration(58 * 60)).toBe('58 min')
    expect(formatDuration(3840)).toBe('1 h 04')
    expect(formatDuration(null)).toBeNull()
  })
})

describe('sessionDurationSeconds', () => {
  it('should_preferTheServerDuration_when_present', async () => {
    const { sessionDurationSeconds } = await import('./history')
    expect(sessionDurationSeconds(draft({ durationSeconds: 600, startedAt: '2026-06-15T10:00:00Z', completedAt: '2026-06-15T11:00:00Z' }))).toBe(600)
  })

  it('should_deriveFromStamps_when_durationIsMissing', async () => {
    const { sessionDurationSeconds } = await import('./history')
    expect(sessionDurationSeconds(draft({ durationSeconds: null, startedAt: '2026-06-15T10:00:00Z', completedAt: '2026-06-15T11:04:00Z' }))).toBe(3840)
  })

  it('should_returnNull_when_stampsAreMissingOrNotPositive', async () => {
    const { sessionDurationSeconds } = await import('./history')
    expect(sessionDurationSeconds(draft({ durationSeconds: null, startedAt: null }))).toBeNull()
    expect(sessionDurationSeconds(draft({ durationSeconds: null, startedAt: '2026-06-15T11:00:00Z', completedAt: '2026-06-15T11:00:00Z' }))).toBeNull()
    expect(sessionDurationSeconds(draft({ durationSeconds: null, startedAt: '2026-06-15T12:00:00Z', completedAt: '2026-06-15T11:00:00Z' }))).toBeNull()
  })
})
