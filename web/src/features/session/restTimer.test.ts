import { describe, expect, it } from 'vitest'
import type { SessionExerciseDraft, SetDraft } from './types'
import { readRestTimer, writeRestTimer, pause, resume, adjust, restFor } from './restTimer'

const set = (overrides: Partial<SetDraft> = {}): SetDraft => ({
  id: 's', setIndex: 0, setType: 'WORKING', reps: 8, repsLabel: null, weightKg: 60,
  perSide: false, durationSeconds: null, distanceKm: null, rpm: null, rir: null, rpe: null,
  restSeconds: null, completed: false, note: null, ...overrides,
})

const exercise = (overrides: Partial<SessionExerciseDraft> = {}): SessionExerciseDraft => ({
  id: 'e', exerciseId: null, customName: 'Bench', orderIndex: 0, kind: 'STRENGTH',
  bodyweight: false, supersetGroup: null, targetSets: null, targetReps: null,
  targetWeightKg: null, targetDurationSeconds: null, targetRestSeconds: null, note: null, sets: [],
  ...overrides,
})

describe('restFor sets', () => {
  it('should_preferTheSetsOwnRest_when_itStatesOne', () => {
    // given / when / then
    expect(restFor('sets', set({ restSeconds: 45 }), exercise({ targetRestSeconds: 90 }), { betweenSets: null, betweenExercises: null })).toBe(45)
  })

  it('should_fallBackToTheExercisesTarget_when_theSetStatesNone', () => {
    // given / when / then
    expect(restFor('sets', set(), exercise({ targetRestSeconds: 90 }), { betweenSets: null, betweenExercises: null })).toBe(90)
  })

  it('should_answerNull_when_neitherStatesARest', () => {
    // given / when / then: no prescription means NO auto-start, not a zero-length rest. An absent
    // target is absent, and starting a 0-second timer would invent one.
    expect(restFor('sets', set(), exercise(), { betweenSets: null, betweenExercises: null })).toBeNull()
  })

  it('should_preserveAPrescribedZero_when_theSetStatesIt', () => {
    // given / when / then: a real zero-second rest is distinct from no rest at all. A `??` chain
    // preserves it; a `||` chain would silently collapse it into the exercise's fallback.
    expect(restFor('sets', set({ restSeconds: 0 }), exercise({ targetRestSeconds: 90 }), { betweenSets: null, betweenExercises: null })).toBe(
      0,
    )
  })

  it('should_preserveAPrescribedZero_when_onlyTheExerciseStatesIt', () => {
    // given / when / then: same trap one level down the chain — a `||` here would fall through to
    // the final `null` instead of returning the prescribed 0.
    expect(restFor('sets', set(), exercise({ targetRestSeconds: 0 }), { betweenSets: null, betweenExercises: null })).toBe(0)
  })
})

describe('restFor after a warm-up', () => {
  it('should_restSixtySeconds_when_aWarmupIsLoggedAndRestIsOn', () => {
    // given: the default is two minutes
    const warmup = set({ setType: 'WARMUP' })

    // when / then: a warm-up does not earn the full between-sets rest, whatever else is prescribed
    expect(restFor('sets', warmup, exercise(), { betweenSets: 120, betweenExercises: 180 })).toBe(60)
    expect(restFor('sets', warmup, exercise({ targetRestSeconds: 90 }), { betweenSets: 120, betweenExercises: 180 })).toBe(60)
  })

  it('should_notRest_when_aWarmupIsLoggedAndBetweenSetsIsOff', () => {
    // given / when / then: Off means off, for warm-ups too
    expect(restFor('sets', set({ setType: 'WARMUP' }), exercise(), { betweenSets: null, betweenExercises: 180 })).toBeNull()
  })
})

describe('rest model', () => {
  it('should_convertLegacyOnceAndRemoveTheOldKey_when_firstRead', () => {
    // Given / When
    localStorage.clear()
    localStorage.setItem('reprise.restTimer.endsAt', '10000')
    expect(readRestTimer(localStorage, 4000)).toEqual({ sessionId: null, endsAt: 10000, remainingMs: null, totalMs: 6000 })
    // Then
    expect(localStorage.getItem('reprise.restTimer.endsAt')).toBeNull()
    expect(readRestTimer(localStorage, 5000)!.totalMs).toBe(6000)
  })

  it('should_pauseResumeAndAdjustWithoutDrift_when_clockMoves', () => {
    // Given
    const timer = { sessionId: null, endsAt: 10000, remainingMs: null, totalMs: 10000 }
    // When / Then
    const paused = pause(timer, 2500)
    expect(paused).toEqual({ sessionId: null, endsAt: null, remainingMs: 7500, totalMs: 10000 })
    expect(resume(paused, 100000)).toEqual({ sessionId: null, endsAt: 107500, remainingMs: null, totalMs: 10000 })
    expect(adjust(paused, 30, 100000)).toEqual({ sessionId: null, endsAt: null, remainingMs: 37500, totalMs: 37500 })
    expect(adjust(timer, -30, 2500)).toEqual({ sessionId: null, endsAt: 2500, remainingMs: null, totalMs: 10000 })
    expect(pause(null, 0)).toBeNull()
    expect(resume(null, 0)).toBeNull()
    expect(adjust(null, 30, 0)).toBeNull()
  })

  it('should_rejectUnreadableAndInvalidShapes_when_storageIsCorrupt', () => {
    // Given / When / Then
    for (const raw of ['garbage', '{}', 'null', '{"endsAt":10,"remainingMs":20,"totalMs":30}', '{"endsAt":null,"remainingMs":-1,"totalMs":30}']) {
      localStorage.clear()
      localStorage.setItem('reprise.restTimer', raw)
      expect(readRestTimer(localStorage, 0)).toBeNull()
    }
    localStorage.clear()
    localStorage.setItem('reprise.restTimer.endsAt', 'bad')
    expect(readRestTimer(localStorage, 0)).toBeNull()
    expect(localStorage.getItem('reprise.restTimer.endsAt')).toBeNull()
  })

  it('should_roundTripAndClear_when_writingTheModel', () => {
    // Given / When / Then
    const timer = { sessionId: null, endsAt: null, remainingMs: 1500, totalMs: 2000 }
    writeRestTimer(localStorage, timer)
    expect(readRestTimer(localStorage, 0)).toEqual(timer)
    writeRestTimer(localStorage, null)
    expect(localStorage.getItem('reprise.restTimer')).toBeNull()
  })

  it('should_applyDefaultsAndPreserveZero_when_resolvingRest', () => {
    // Given / When / Then
    const defaults = { betweenSets: 120, betweenExercises: 180 }
    expect(restFor('sets', set(), exercise(), defaults)).toBe(120)
    expect(restFor('sets', set({ restSeconds: 0 }), exercise(), defaults)).toBe(0)
    expect(restFor('sets', set(), exercise({ targetRestSeconds: 90 }), defaults)).toBe(90)
    expect(restFor('units', set({ restSeconds: 45 }), exercise(), defaults)).toBe(180)
    expect(restFor('units', set({ restSeconds: 45 }), exercise(), { betweenSets: null, betweenExercises: null })).toBe(45)
    expect(restFor('sets', set(), exercise(), { betweenSets: null, betweenExercises: null })).toBeNull()
  })
})
