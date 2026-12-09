import { describe, expect, it } from 'vitest'
import {
  entrySummary,
  formatRoutine,
  formatRoutineCreatePreview,
  formatRoutineDeletePreview,
  formatRoutineFromSessionPreview,
  formatRoutineUpdatePreview,
  formatRoutinePage,
  formatRoutineWrite,
} from './routines.js'

const R = '0199aaaa-0000-7000-8000-0000000000aa'
const E1 = '0199aaaa-0000-7000-8000-0000000000e1'

function clean(t: string) {
  expect(t).not.toContain('undefined')
  expect(t).not.toContain('null')
  expect(t).not.toContain('{')
}

describe('formatRoutinePage', () => {
  it('should_say_none_found_when_empty', () => {
    // Given / When / Then
    expect(formatRoutinePage({ items: [], hasMore: false })).toBe('No routines found.')
  })

  it('should_list_routines_and_flag_archived_when_populated', () => {
    // Given
    const t = formatRoutinePage({
      items: [{ id: R, name: 'Push A', exerciseCount: 5, archived: false }, { id: 'r2', name: 'Old', archived: true }],
      nextCursor: 'RC', hasMore: true,
    })
    // Then
    expect(t).toContain(R)
    expect(t).toContain('Push A')
    expect(t).toContain('5 exercises')
    expect(t).toContain('archived')
    expect(t).toContain('cursor: "RC"')
    clean(t)
  })
})

describe('entrySummary', () => {
  it('should_formatAllPresentFields_when_populated', () => {
    // Given
    const entry = {
      kind: 'STRENGTH',
      bodyweight: true,
      targetSets: 3,
      targetReps: '8-10',
      targetRestSeconds: 90,
      targetDurationSeconds: 60,
      note: 'slow tempo',
    }
    // When
    const text = entrySummary(entry)
    // Then
    expect(text).toBe('STRENGTH | bodyweight | target: 3 x 8-10 | hold: 60 s | rest: 90 s | note: slow tempo')
  })

  it('should_handlePartialTarget_when_onlySetsOrRepsPresent', () => {
    // Given / When / Then
    expect(entrySummary({ targetSets: 4 })).toBe('target: 4 x ?')
    expect(entrySummary({ targetReps: '12' })).toBe('target: ? x 12')
  })

  it('should_formatStartingWeight_when_present', () => {
    // Given
    const entry = {
      targetSets: 3,
      targetReps: '8',
      targetWeightKg: 40,
    }
    // When
    const text = entrySummary(entry)
    // Then
    expect(text).toBe('target: 3 x 8 | start: 40 kg')
  })

  it('should_formatPerSetReps_when_present', () => {
    // Given
    const entry = {
      kind: 'STRENGTH',
      targetSets: 3,
      targetSetReps: ['12', '10', '8'],
    }
    // When
    const text = entrySummary(entry)
    // Then
    expect(text).toBe('STRENGTH | target: 12 / 10 / 8')
  })

  it('should_formatPerSetWeights_when_present', () => {
    // Given
    const entry = {
      kind: 'STRENGTH',
      targetSets: 3,
      targetSetReps: ['12', '10', '8'],
      targetSetWeightsKg: [60, null, 80],
    }
    // When
    const text = entrySummary(entry)
    // Then
    expect(text).toBe('STRENGTH | target: 12 / 10 / 8 | start: 60 / – / 80 kg')
  })

  it('should_formatPerSetWeightsAndRepsTogether_when_allWeightsPresent', () => {
    // Given
    const entry = {
      kind: 'STRENGTH',
      targetSets: 3,
      targetSetReps: ['12', '10', '8'],
      targetSetWeightsKg: [60, 65, 70],
    }
    // When
    const text = entrySummary(entry)
    // Then
    expect(text).toBe('STRENGTH | target: 12 / 10 / 8 | start: 60 / 65 / 70 kg')
  })


  it('should_omitMissingFields_when_nullOrUndefined', () => {
    // Given
    const entry = {
      kind: null,
      bodyweight: null,
      targetSets: null,
      targetReps: undefined,
      targetRestSeconds: null,
      targetDurationSeconds: undefined,
      note: null,
    }
    // When
    const text = entrySummary(entry)
    // Then
    expect(text).toBe('')
  })
})

describe('formatRoutine', () => {
  it('should_render_exercises_in_order_when_detail', () => {
    // Given
    const t = formatRoutine({
      id: R, name: 'Push A', description: 'chest day', archived: false,
      exercises: [
        { id: 'x1', exerciseId: 'ex-1', customName: 'Bench', orderIndex: 0, kind: 'STRENGTH', targetSets: 3, targetReps: '8-10', targetRestSeconds: 90, note: 'pause' },
        { id: 'x2', exerciseId: 'ex-2', orderIndex: 1, kind: 'HOLD', targetSets: 3, targetDurationSeconds: 45 },
      ],
    })
    // Then
    expect(t).toContain('chest day')
    expect(t.indexOf('Bench')).toBeLessThan(t.indexOf('ex-2'))
    expect(t).toContain('3 x 8-10')
    expect(t).toContain('90 s')
    expect(t).toContain('45 s')
    expect(t).toContain('pause')
    clean(t)
  })

  it('should_numberEntriesAndShowVersion_when_formattingARoutine', () => {
    // Given
    const r = { id: R, name: 'Lower B', version: 4, archived: false, exercises: [
      { id: 'c1', exerciseId: E1, orderIndex: 0, kind: 'STRENGTH', bodyweight: false, targetSets: 3, targetReps: '8' },
      { id: 'c2', customName: 'Wall march', orderIndex: 1, kind: 'CARDIO', bodyweight: true, targetDurationSeconds: 60 },
    ] }
    // When
    const text = formatRoutine(r)
    // Then
    expect(text).toContain(`Routine Lower B (id ${R}), version 4`)
    expect(text).toContain(`#1 exercise (exerciseId ${E1}) | STRENGTH | target: 3 x 8`)
    expect(text).toContain('#2 Wall march (exerciseId custom) | CARDIO | bodyweight | hold: 60 s')
  })

  it('should_showArchivedTag_when_routineArchived', () => {
    // Given
    const r = { id: R, name: 'Lower B', version: 4, archived: true, exercises: [] }
    // When
    const text = formatRoutine(r)
    // Then
    expect(text).toContain(`Routine Lower B (id ${R}), version 4 [archived]`)
  })
})

describe('formatRoutineWrite', () => {
  it('should_startWithSavedLineAndShowVersion_when_formattingWrite', () => {
    // Given
    const r = { id: R, name: 'Lower B', version: 4, archived: false, exercises: [] }
    // When
    const text = formatRoutineWrite(r)
    // Then
    expect(text.startsWith('Saved. The Reprise app shows this after its next sync.')).toBe(true)
    expect(text).toContain('version 4')
    clean(text)
  })
})

describe('formatRoutineDeletePreview', () => {
  it('should_warnAndOfferArchive_when_previewingADelete', () => {
    // When
    const text = formatRoutineDeletePreview({ id: R, name: 'Old PPL', version: 2, archived: false, exercises: [{ id: 'c' }, { id: 'd' }] }, 'To delete it, call delete_routine again with the same arguments plus dryRun: false and expectedVersion: 2')
    // Then
    expect(text).toContain('Preview — nothing has been changed.')
    expect(text).toContain('Would delete routine Old PPL')
    expect(text).toContain('2 exercises')
    expect(text).toContain('Nothing in Reprise can restore it')
    expect(text).toContain('update_routine with archived: true')
    expect(text.trimEnd().endsWith('expectedVersion: 2')).toBe(true)
  })

  it('should_showArchivedFlagAndZeroExercises_when_routineArchivedAndEmpty', () => {
    // When
    const text = formatRoutineDeletePreview({ id: R, name: 'Old PPL', version: 1, archived: true, exercises: [] }, undefined)
    // Then
    expect(text).toContain('version 1 [archived], 0 exercises.')
    expect(text).not.toContain('undefined')
  })
})

describe('routine preview formatters', () => {
  it('should_listEntriesAndFollowUp_when_previewingACreate', () => {
    // Given
    const t = formatRoutineCreatePreview(
      { id: R, name: 'Lower B', description: 'd', exercises: [{ id: E1, exerciseId: R, orderIndex: 0, targetSets: 3, targetReps: '6' }] },
      ['Nordic curl'], 'Home', 'FOLLOW',
    )
    // When / Then
    expect(t).toContain('Preview — nothing has been changed.')
    expect(t).toContain(`Would create routine Lower B (id ${R})`)
    expect(t).toContain('Place: Home')
    expect(t).toContain('#1 Nordic curl')
    expect(t).toContain('3 x 6')
    expect(t.trimEnd().endsWith('FOLLOW')).toBe(true)
    clean(t)
  })

  it('should_showTheServerRoutineAndFollowUp_when_previewingFromSession', () => {
    // Given
    const t = formatRoutineFromSessionPreview({ id: R, name: 'Push', version: 0, exercises: [] }, 'FOLLOW')
    // When / Then
    expect(t).toContain('The server composed this routine and stored nothing.')
    expect(t).toContain('Routine Push')
    expect(t).toContain('version 0 (set on write)')
    expect(t.trimEnd().endsWith('FOLLOW')).toBe(true)
  })
})

describe('formatRoutineUpdatePreview', () => {
  it('should_sayNothingWouldChange_when_noFieldOrEntryDiffers', () => {
    // Given
    const routine = { id: R, name: 'A', version: 2, archived: false, exercises: [{ id: E1, customName: 'Squat', orderIndex: 0, targetSets: 3 }] }
    const body = { name: 'A', description: null, placeId: null, archived: false, clientUpdatedAt: 'x', exercises: [{ id: E1, exerciseId: null, customName: 'Squat', orderIndex: 0, supersetGroup: null, targetSets: 3, targetReps: null, targetRestSeconds: null, targetDurationSeconds: null, targetWeightKg: null, note: null }] }
    // When
    const t = formatRoutineUpdatePreview(routine, body, [1], [], undefined, { routineId: R, dryRun: true, exercises: [{ from: 1 }] }, 'CONFIRM')
    // Then
    expect(t).toContain('Nothing would change.')
    expect(t).toContain('#1 (was #1) Squat (unchanged)')
    expect(t.trimEnd().endsWith('CONFIRM')).toBe(true)
    clean(t)
  })

  it('should_notRewriteUserText_when_theNameContainsVersionUnknown', () => {
    // Given
    const t = formatRoutineFromSessionPreview({ id: R, name: 'Training, version unknown', version: 0, exercises: [] }, 'FOLLOW')
    // When / Then
    expect(t.split('\n')[0]).toBe('Preview — nothing has been changed.')
    expect(t).toContain('Routine Training, version unknown (id')
    expect(t).toContain('version 0 (set on write)')
  })

  const body = (over: Record<string, unknown> = {}) => ({ name: 'A', description: null, placeId: null, archived: false, clientUpdatedAt: 'x', exercises: [], ...over })
  const args = (over: Record<string, unknown> = {}) => ({ routineId: R, dryRun: true, ...over }) as Parameters<typeof formatRoutineUpdatePreview>[5]

  it('should_reportAChange_when_clearingADescriptionThatIsLiterallyCleared', () => {
    // Given
    const routine = { id: R, name: 'A', version: 2, description: '(cleared)' }
    // When
    const t = formatRoutineUpdatePreview(routine, body(), [], [], undefined, args({ description: null }), undefined)
    // Then
    expect(t).not.toContain('Nothing would change.')
    expect(t).not.toContain('(unchanged)')
  })

  it('should_reportNoChange_when_clearingAnAlreadyAbsentDescription', () => {
    // Given
    const routine = { id: R, name: 'A', version: 2 }
    // When
    const t = formatRoutineUpdatePreview(routine, body(), [], [], undefined, args({ description: null }), undefined)
    // Then
    expect(t).toContain('Description: (none) → (none) (unchanged)')
    expect(t).toContain('Nothing would change.')
  })

  it('should_reportAChange_when_aClearedTargetRendersLikeTheStoredOne', () => {
    // Given: a stored literal "?" and a cleared target both render as "?"
    const routine = { id: R, name: 'A', version: 2, exercises: [{ id: E1, customName: 'Squat', orderIndex: 0, targetSets: 3, targetReps: '?' }] }
    const entry = { id: E1, exerciseId: null, customName: 'Squat', orderIndex: 0, supersetGroup: null, targetSets: 3, targetReps: null, targetRestSeconds: null, targetDurationSeconds: null, targetWeightKg: null, note: null }
    // When
    const t = formatRoutineUpdatePreview(routine, body({ exercises: [entry] }), [1], [], undefined, args({ exercises: [{ from: 1, targetReps: null }] }), undefined)
    // Then
    expect(t).not.toContain('Nothing would change.')
    expect(t).not.toContain('(unchanged)')
    expect(t).toContain('#1 (was #1) Squat | changes targetReps')
  })

  it('should_reportAChange_when_anEmptyNoteIsCleared', () => {
    // Given
    const routine = { id: R, name: 'A', version: 2, exercises: [{ id: E1, customName: 'Squat', orderIndex: 0, note: '' }] }
    const entry = { id: E1, exerciseId: null, customName: 'Squat', orderIndex: 0, supersetGroup: null, targetSets: null, targetReps: null, targetRestSeconds: null, targetDurationSeconds: null, targetWeightKg: null, note: null }
    // When
    const t = formatRoutineUpdatePreview(routine, body({ exercises: [entry] }), [1], [], undefined, args({ exercises: [{ from: 1, note: null }] }), undefined)
    // Then
    expect(t).not.toContain('Nothing would change.')
    expect(t).toContain('changes note')
  })

  it('should_showHeadingWithEmptyList_when_theRoutineIsEmptied', () => {
    // Given
    const routine = { id: R, name: 'A', version: 2, exercises: [{ id: E1, customName: 'Squat', orderIndex: 0 }] }
    // When
    const t = formatRoutineUpdatePreview(routine, body(), [], [], undefined, args({ exercises: [], removeExercises: [1] }), undefined)
    // Then
    expect(t).toContain('Exercises after the change:')
    expect(t).toContain('Removed: #1 Squat')
  })

  it('shows the starting weight in the routine preview and as a changed field', () => {
    // Given
    const routine = { id: R, name: 'A', version: 2, exercises: [{ id: E1, customName: 'Squat', orderIndex: 0, targetWeightKg: 40 }] }
    const entry = {
      id: E1, exerciseId: null, customName: 'Squat', orderIndex: 0, supersetGroup: null,
      targetSets: null, targetReps: null, targetRestSeconds: null, targetDurationSeconds: null, targetWeightKg: 45, note: null,
    }
    // When
    const t = formatRoutineUpdatePreview(routine, body({ exercises: [entry] }), [1], [], undefined, args({ exercises: [{ from: 1, targetWeightKg: 45 }] }), undefined)
    // Then
    expect(t).toContain('start: 40 kg → start: 45 kg')
    expect(t).not.toContain('Nothing would change.')
  })

  it('should_reportNoChange_when_entriesHaveIdenticalArrays', () => {
    // Given
    const routine = {
      id: R,
      name: 'A',
      version: 2,
      exercises: [{
        id: E1,
        customName: 'Squat',
        orderIndex: 0,
        kind: 'STRENGTH',
        targetSets: 3,
        targetSetReps: ['12', '10', '8'],
        targetSetWeightsKg: [60, null, 80],
      }],
    }
    const entry = {
      id: E1,
      exerciseId: null,
      customName: 'Squat',
      orderIndex: 0,
      kind: 'STRENGTH',
      supersetGroup: null,
      targetSets: 3,
      targetReps: null,
      targetRestSeconds: null,
      targetDurationSeconds: null,
      targetWeightKg: null,
      targetSetReps: ['12', '10', '8'],
      targetSetWeightsKg: [60, null, 80],
      note: null,
    }
    // When
    const t = formatRoutineUpdatePreview(routine, body({ exercises: [entry] }), [1], [], undefined, args({ exercises: [{ from: 1 }] }), undefined)
    // Then
    expect(t).toContain('Nothing would change.')
    expect(t).toContain('#1 (was #1) Squat (unchanged)')
  })

  it('should_detectArrayChange_when_perSetRepsDiffer', () => {
    // Given
    const routine = {
      id: R,
      name: 'A',
      version: 2,
      exercises: [{
        id: E1,
        customName: 'Squat',
        orderIndex: 0,
        kind: 'STRENGTH',
        targetSets: 3,
        targetSetReps: ['12', '10', '8'],
      }],
    }
    const entry = {
      id: E1,
      exerciseId: null,
      customName: 'Squat',
      orderIndex: 0,
      kind: 'STRENGTH',
      supersetGroup: null,
      targetSets: 3,
      targetReps: null,
      targetRestSeconds: null,
      targetDurationSeconds: null,
      targetWeightKg: null,
      targetSetReps: ['12', '10', '6'],
      note: null,
    }
    // When
    const t = formatRoutineUpdatePreview(routine, body({ exercises: [entry] }), [1], [], undefined, args({ exercises: [{ from: 1 }] }), undefined)
    // Then
    expect(t).not.toContain('Nothing would change.')
    expect(t).toContain('target: 12 / 10 / 8 → STRENGTH | target: 12 / 10 / 6')
  })
})
