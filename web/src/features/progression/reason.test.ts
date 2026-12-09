import { describe, expect, it } from 'vitest'
import { formatReason, formatStepSource } from './reason'
import type { Reason } from './types'

describe('formatReason', () => {
  it('should_renderEveryCode_when_aReasonIsFormatted', () => {
    // Given: every code, including each hold cause
    const cases: [Reason, string][] = [
      [{ code: 'LINEAR_UP', fromKg: 100, toKg: 102.5, reps: 15, date: '2026-09-24', source: { tier: 'DEFAULT', equipment: 'barbell' } }, '+2.5 kg — all 15 reps at 100 kg on 24 Sep'],
      [{ code: 'DOUBLE_REPS_UP', from: 9, to: 10, lo: 8, hi: 12 }, '10 reps'],
      [{ code: 'DOUBLE_WEIGHT_UP', fromKg: 20, toKg: 22, lo: 8, hi: 12, source: { tier: 'DEFAULT', equipment: 'dumbbell' } }, '+2 kg'],
      [{ code: 'TIME_UP', fromSeconds: 30, toSeconds: 35 }, '+5 s'],
      [{ code: 'HOLD_MISS', cause: { type: 'REPS_BELOW', setNumber: 2, reps: 4, target: 5 }, streak: 1 }, 'set 2'],
      [{ code: 'HOLD_MISS', cause: { type: 'SHORT_SETS', completed: 2, target: 3 }, streak: 2 }, '2 of 3 sets'],
      [{ code: 'HOLD_MISS', cause: { type: 'ZERO_SETS' }, streak: 3, atFloor: true }, 'lightest'],
      [{ code: 'DELOAD', from: 100, to: 90, unit: 'kg', source: { tier: 'DEFAULT', equipment: 'barbell' } }, '90 kg'],
      [{ code: 'TOP_OF_RACK', placeName: 'Home' }, 'Home'],
      [{ code: 'TOP_OF_RANGE_BODYWEIGHT' }, 'harder variation'],
      [{ code: 'UNJUDGED' }, 'no numeric target'],
      [{ code: 'FIRST_TIME' }, 'First time'],
      [{ code: 'MIXED_WEIGHTS' }, 'mixed weights'],
      [{ code: 'REPEATED_EXERCISE' }, 'more than once'],
      [{ code: 'NO_RULE' }, 'No progression rule'],
    ]
    // When / Then
    for (const [reason, text] of cases) expect(formatReason(reason)).toContain(text)
  })

  it('should_nameTheTier_when_aStepSourceIsFormatted', () => {
    // Given / When / Then
    expect(formatStepSource({ tier: 'RACK', placeName: 'Home' })).toContain('Home')
    expect(formatStepSource({ tier: 'LEARNED', sessions: 3 })).toContain('3 sessions')
    expect(formatStepSource({ tier: 'DEFAULT', equipment: null })).toContain('usual step')
  })

  it('should_formatDeltasWithoutFloatingPointArtifacts_when_subtractionHasRemainder', () => {
    // Given: LINEAR_UP from 20.1 to 22.6
    const reason: Reason = { code: 'LINEAR_UP', fromKg: 20.1, toKg: 22.6, reps: 5, date: '2026-09-24', source: { tier: 'DEFAULT', equipment: 'barbell' } }
    const formatted = formatReason(reason)
    // When / Then
    expect(formatted).toContain('+2.5 kg')
    expect(formatted).not.toContain('0000')
  })

  it('should_describePyramidMovesWithTheApprovedPerSetCopy', () => {
    const source = { tier: 'DEFAULT' as const, equipment: 'barbell' }
    expect(formatReason({ code: 'PYRAMID_UP', fromKg: [60, 65, 70], toKg: [62.5, 67.5, 72.5], reps: [12, 10, 8], date: '2026-10-15', source }))
      .toBe('+2.5 kg each set — hit 12 / 10 / 8 on 15 Oct')
    expect(formatReason({ code: 'PYRAMID_UP', fromKg: [60, 65, 70], toKg: [62, 68, 75], reps: [12, 10, 8], date: '2026-10-15', source }))
      .toBe('Up one step each set — hit 12 / 10 / 8 on 15 Oct')
    expect(formatReason({ code: 'PYRAMID_DELOAD', fromKg: [60, 65, 70], toKg: [57.5, 62.5, 67.5], source }))
      .toBe('Deload every set one step after three misses')
  })

  it('should_showOnePoundDelta_when_equalPoundStepsRoundToDifferentKilogramDeltas', () => {
    expect(formatReason({ code: 'PYRAMID_UP', fromKg: [61.23, 65.77, 70.31], toKg: [63.5, 68.04, 72.57],
      reps: [12, 10, 8], date: '2026-10-15', source: { tier: 'DEFAULT', equipment: 'barbell', unit: 'lb' } }, 'lb'))
      .toBe('+5 lb each set — hit 12 / 10 / 8 on 15 Oct')
  })
})

it('should_convertWeightReasonsButKeepSeconds_when_theUnitIsPounds', () => {
  const source = { tier: 'DEFAULT' as const, equipment: 'barbell' }
  expect(formatReason({ code: 'LINEAR_UP', fromKg: 100, toKg: 102.5, reps: 5, date: '2026-09-24', source }, 'lb')).toBe('+5.5 lb — all 5 reps at 220.5 lb on 24 Sep')
  expect(formatReason({ code: 'DOUBLE_WEIGHT_UP', fromKg: 20, toKg: 22, lo: 8, hi: 12, source }, 'lb')).toBe('+4.4 lb — reached 12 reps; reset to 8')
  expect(formatReason({ code: 'DELOAD', from: 100, to: 90, unit: 'kg', source }, 'lb')).toBe('Deload from 220.5 to 198.4 lb after three misses')
  expect(formatReason({ code: 'DELOAD', from: 100, to: 90, unit: 's', source: null }, 'lb')).toBe('Deload from 100 to 90 s after three misses')
})

it('should_nameTheRungInTheRacksUnit_when_aNativeRackSourceIsFormatted', () => {
  // Given / When / Then
  expect(formatStepSource({ tier: 'RACK', placeName: 'Home', rung: { value: 190, unit: 'lb' } })).toBe('Next rung on this rack: 190 lb')
  expect(formatStepSource({ tier: 'RACK', placeName: 'Home' })).toBe('loadable at Home')
})

it('should_sayTheDefaultCameFromTheDisplayUnit_when_aPoundDefaultIsFormatted', () => {
  // Given / When / Then: kg wording unchanged
  expect(formatStepSource({ tier: 'DEFAULT', equipment: 'barbell', unit: 'lb' })).toBe('Usual 5 lb step for barbell, from your display unit.')
  expect(formatStepSource({ tier: 'DEFAULT', equipment: 'barbell' })).toBe('usual step for barbell')
})
