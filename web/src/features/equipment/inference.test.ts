import { describe, expect, it } from 'vitest'
import { observeLadder, SESSION_FLOOR } from './inference'
import type { MirroredRow } from '../../db/schema'

const session = (id: string, placeId: string | null, sets: object[]): MirroredRow => ({
  id, version: 0, updatedAt: '2026-09-01T10:00:00Z', deletedAt: null, clientUpdatedAt: null,
  data: { placeId, status: 'COMPLETED', exercises: [{ exerciseId: 'bench', setType: 'WORKING', sets }] },
})
const set = (weightKg: number, over: object = {}) =>
  ({ weightKg, setType: 'WORKING', completed: true, ...over })

describe('observeLadder', () => {
  it('should_reportTheHandoffsCardValues_when_thereAreSixSessionsHere', () => {
    // given: screen 06's own numbers — chips 16 18 20 22 24, jump 2, range 16-24, 6 sessions
    const rows = [16, 18, 20, 22, 24, 20].map((w, i) => session(`s${i}`, 'gym', [set(w)]))

    // when
    const observed = observeLadder(rows, 'gym', { exerciseId: 'bench' })

    // then
    expect(observed).toEqual({
      weights: [16, 18, 20, 22, 24], smallestJumpKg: 2, rangeKg: [16, 24], sessions: 6,
    })
  })

  it('should_returnNothing_when_thereIsOneSessionShortOfTheFloor', () => {
    // given: "two or three sessions is enough to suggest; below that, suggest nothing"
    const rows = [16, 18].map((w, i) => session(`s${i}`, 'gym', [set(w)]))
    expect(observeLadder(rows, 'gym', { exerciseId: 'bench' })).toBeNull()
    expect(SESSION_FLOOR).toBe(3)
  })

  it('should_suggest_when_theFloorIsExactlyMet', () => {
    const rows = [16, 18, 20].map((w, i) => session(`s${i}`, 'gym', [set(w)]))
    expect(observeLadder(rows, 'gym', { exerciseId: 'bench' })?.sessions).toBe(3)
  })

  it('should_ignoreAnotherPlacesSessions_when_theSameLiftWasDoneElsewhere', () => {
    // given: the ladder is per place; a hotel gym's loads are not this gym's
    const rows = [
      ...[16, 18, 20].map((w, i) => session(`h${i}`, 'hotel', [set(w)])),
      ...[40, 42].map((w, i) => session(`g${i}`, 'gym', [set(w)])),
    ]
    expect(observeLadder(rows, 'gym', { exerciseId: 'bench' })).toBeNull()
  })

  it('should_excludeWarmups_when_theSessionCarriesThem', () => {
    // given: a warm-up ladder is a different ladder; set_type has distinguished them since V4
    const rows = [1, 2, 3].map((i) =>
      session(`s${i}`, 'gym', [set(20, { setType: 'WARMUP' }), set(60)]))
    expect(observeLadder(rows, 'gym', { exerciseId: 'bench' })?.weights).toEqual([60])
  })

  it('should_excludeABodyweightExercise_when_theWeightIsAddedLoad', () => {
    // given: with is_bodyweight, weightKg means ADDED load, so pooling it with absolute loads
    // would produce a meaningless range (V15's own comment)
    const rows = [1, 2, 3].map((i) => ({
      ...session(`s${i}`, 'gym', []),
      data: { placeId: 'gym', status: 'COMPLETED', exercises: [
        { exerciseId: 'dip', bodyweight: true, sets: [set(10)] }] },
    })) as MirroredRow[]
    expect(observeLadder(rows, 'gym', { exerciseId: 'dip' })).toBeNull()
  })

  it('should_matchAFreeTextExercise_when_theKeyIsACustomName', () => {
    const rows = [1, 2, 3].map((i) => ({
      ...session(`s${i}`, 'gym', []),
      data: { placeId: 'gym', status: 'COMPLETED', exercises: [
        { exerciseId: null, customName: 'Landmine press', sets: [set(30)] }] },
    })) as MirroredRow[]
    expect(observeLadder(rows, 'gym', { customName: 'landmine PRESS' })?.weights).toEqual([30])
  })

  it('should_reportNoJump_when_onlyOneWeightWasEverUsed', () => {
    const rows = [1, 2, 3].map((i) => session(`s${i}`, 'gym', [set(20)]))
    expect(observeLadder(rows, 'gym', { exerciseId: 'bench' })?.smallestJumpKg).toBeNull()
  })

  it('should_countTheSessionOnce_when_itHoldsSeveralMatchingSets', () => {
    // given: three sessions, one of which logs the same exercise twice
    const rows = [
      session('s0', 'gym', [set(16)]),
      session('s1', 'gym', [set(18)]),
      {
        ...session('s2', 'gym', []),
        data: {
          placeId: 'gym', status: 'COMPLETED',
          exercises: [
            { exerciseId: 'bench', setType: 'WORKING', sets: [set(20)] },
            { exerciseId: 'bench', setType: 'WORKING', sets: [set(22)] },
          ],
        },
      } as MirroredRow,
    ]

    // then: sessions is 3, not 4 — the card counts sessions, not sets
    expect(observeLadder(rows, 'gym', { exerciseId: 'bench' })?.sessions).toBe(3)
  })

  it('should_computeAnExactSmallestJump_when_floatKgSubtractionWouldDrift', () => {
    // given: 20.2 - 20.1 is 0.09999999999999787 in float64, not 0.1 — verified in node. This ladder
    // feeds `chips.ts`'s ceiling directly, so a float smallest jump becomes a user-visible wrong
    // weight, not just a display rounding artefact.
    const rows = [20.1, 20.2, 20.35].map((w, i) => session(`s${i}`, 'gym', [set(w)]))

    // when
    const observed = observeLadder(rows, 'gym', { exerciseId: 'bench' })

    // then
    expect(observed?.smallestJumpKg).toBe(0.1)
  })
})
