import { describe, expect, it } from 'vitest'
import type { MirroredRow } from '../../db/schema'
import { eligibleSetsFor, lastValuesByExercise } from './lastValues'

const BENCH = '018f0000-0000-7000-8000-00000000bench'
const SQUAT = '018f0000-0000-7000-8000-00000000squat'

/** A mirrored session row, shaped as the detail body the feed stores whole. */
function session(
  id: string,
  performedOn: string,
  status: 'DRAFT' | 'COMPLETED',
  exercises: unknown[],
): MirroredRow {
  return {
    id,
    version: 0,
    updatedAt: `${performedOn}T10:00:00Z`,
    deletedAt: null,
    clientUpdatedAt: null,
    data: { performedOn, status, exercises },
  }
}

function entry(exerciseId: string, orderIndex: number, sets: unknown[]) {
  return { id: `e-${exerciseId}-${orderIndex}`, exerciseId, orderIndex, sets }
}

function set(setIndex: number, setType: string, reps: number, weightKg: number) {
  return { id: `s-${setIndex}`, setIndex, setType, reps, weightKg, perSide: false, restSeconds: 90 }
}

describe('eligibleSetsFor', () => {
  it('should_readTheMostRecentCompletedSession_when_severalContainTheExercise', () => {
    // given
    const sessions = [
      session('a', '2026-08-01', 'COMPLETED', [entry(BENCH, 0, [set(0, 'WORKING', 8, 60)])]),
      session('b', '2026-08-20', 'COMPLETED', [entry(BENCH, 0, [set(0, 'WORKING', 8, 70)])]),
    ]

    // when
    const eligible = eligibleSetsFor(sessions, BENCH)

    // then
    expect(eligible.map((s) => s.weightKg)).toEqual([70])
  })

  it('should_ignoreDrafts_when_pickingTheSessionToReadFrom', () => {
    // given a draft newer than the last completed session
    const sessions = [
      session('a', '2026-08-20', 'COMPLETED', [entry(BENCH, 0, [set(0, 'WORKING', 8, 70)])]),
      session('b', '2026-08-26', 'DRAFT', [entry(BENCH, 0, [set(0, 'WORKING', 8, 999)])]),
    ]

    // when
    const eligible = eligibleSetsFor(sessions, BENCH)

    // then: a draft is a session in progress. Prefilling from one populates today from a workout
    // that has not happened.
    expect(eligible.map((s) => s.weightKg)).toEqual([70])
  })

  it('should_excludeWarmUps_when_readingTheSets', () => {
    // given
    const sessions = [
      session('a', '2026-08-20', 'COMPLETED', [
        entry(BENCH, 0, [set(0, 'WARMUP', 10, 20), set(1, 'WORKING', 8, 70)]),
      ]),
    ]

    // when
    const eligible = eligibleSetsFor(sessions, BENCH)

    // then: the empty bar is not what you did last time
    expect(eligible.map((s) => s.weightKg)).toEqual([70])
  })

  it('should_concatenateBothEntries_when_theExerciseWasLoggedTwiceInOneSession', () => {
    // given
    const sessions = [
      session('a', '2026-08-20', 'COMPLETED', [
        entry(BENCH, 0, [set(0, 'WORKING', 8, 70)]),
        entry(SQUAT, 1, [set(0, 'WORKING', 5, 100)]),
        entry(BENCH, 2, [set(0, 'WORKING', 6, 75)]),
      ]),
    ]

    // when
    const eligible = eligibleSetsFor(sessions, BENCH)

    // then: in orderIndex order. Taking only the first entry discards the second half of a session.
    expect(eligible.map((s) => s.weightKg)).toEqual([70, 75])
  })

  it('should_returnEmpty_when_theExerciseHasNeverBeenLogged', () => {
    // given / when
    const eligible = eligibleSetsFor([], BENCH)

    // then: empty, not undefined — the caller composes a session either way
    expect(eligible).toEqual([])
  })

  it('should_keepEachEntrysSetsTogether_when_theExerciseWasLoggedTwiceWithSeveralSetsEach', () => {
    // given one completed session where the same exercise appears twice, each time with 2+ sets
    const sessions = [
      session('a', '2026-08-20', 'COMPLETED', [
        entry(BENCH, 0, [set(0, 'WORKING', 8, 60), set(1, 'WORKING', 8, 65), set(2, 'WORKING', 6, 70)]),
        entry(BENCH, 2, [set(0, 'WORKING', 5, 80), set(1, 'WORKING', 5, 85)]),
      ]),
    ]

    // when
    const eligible = eligibleSetsFor(sessions, BENCH)

    // then: the first entry's block in full, then the second's. Every entry numbers its sets from
    // zero, so a sort across the concatenated list interleaves them — A60 B80 A65 B85 A70 — and the
    // composer would then prefill today's sets from the wrong block.
    expect(eligible.map((s) => s.weightKg)).toEqual([60, 65, 70, 80, 85])
  })
})

describe('lastValuesByExercise', () => {
  it('should_answerEveryRequestedExercise_when_someHaveNoHistory', () => {
    // given
    const sessions = [
      session('a', '2026-08-20', 'COMPLETED', [entry(BENCH, 0, [set(0, 'WORKING', 8, 70)])]),
    ]

    // when
    const byExercise = lastValuesByExercise(sessions, [BENCH, SQUAT])

    // then: a key for each, so the composer never has to distinguish absent from empty
    expect(byExercise.get(BENCH)?.length).toBe(1)
    expect(byExercise.get(SQUAT)).toEqual([])
  })
})
