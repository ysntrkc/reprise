import { describe, expect, it } from 'vitest'
import type { PerSetEntry } from './perSet'
import { commitCell, entryFromRows, missingRepsSet, rowsOf } from './setRows'

describe('rowsOf', () => {
  it('should_repeatTheScalars_when_theEntryIsUniform', () => {
    expect(rowsOf({ targetSets: 3, targetReps: '10', targetWeightKg: 60 }))
      .toEqual({ reps: ['10', '10', '10'], weights: [60, 60, 60] })
  })

  it('should_readTheArrays_when_theEntryVaries', () => {
    expect(rowsOf({ targetSets: 3, targetSetReps: ['12', '10', '8'], targetSetWeightsKg: [60, null, 80] }))
      .toEqual({ reps: ['12', '10', '8'], weights: [60, null, 80] })
  })

  it.each([undefined, 0, Number.NaN])('should_showOneEmptyRow_when_theCountIs_%s', (targetSets) => {
    expect(rowsOf({ targetSets })).toEqual({ reps: [''], weights: [null] })
  })
})

describe('commitCell', () => {
  const empty = (value: string) => value.trim() === ''

  it('should_fillEveryRow_when_theOtherRowsWereEmpty', () => {
    expect(commitCell(['', '', ''], 1, '10', empty)).toEqual(['10', '10', '10'])
  })

  it('should_changeOneRow_when_anotherRowHasAValue', () => {
    expect(commitCell(['10', '10', '10'], 2, '8', empty)).toEqual(['10', '10', '8'])
  })

  it('should_notFillDownAnEmptyValue_when_clearingTheOnlyFilledRow', () => {
    expect(commitCell(['10', '', ''], 0, '', empty)).toEqual(['', '', ''])
  })
})

describe('entryFromRows', () => {
  it('should_saveScalars_when_everyRowIsEqual', () => {
    const next = entryFromRows({ targetSets: 1 }, { reps: ['10', '10', '10'], weights: [null, null, null] }, true)
    expect(next).toEqual({ targetSets: 3, targetReps: '10' })
  })

  it('should_saveArrays_when_theRowsDiffer', () => {
    const next = entryFromRows({ targetSets: 3, targetReps: '10' }, { reps: ['12', '10', '8'], weights: [60, 70, 80] }, true)
    expect(next).toEqual({ targetSets: 3, targetSetReps: ['12', '10', '8'], targetSetWeightsKg: [60, 70, 80] })
  })

  it('should_keepALegacyNullCount_when_onlyAValueChangedAndTheResultIsUniform', () => {
    const next = entryFromRows<PerSetEntry>({ targetReps: '10' }, { reps: ['8'], weights: [null] }, false)
    expect(next.targetSets).toBeUndefined()
    expect(next.targetReps).toBe('8')
  })
})

describe('missingRepsSet', () => {
  it('should_nameTheFirstSetWithoutReps_when_someRowsAreFilled', () => {
    expect(missingRepsSet({ targetSetReps: ['12', ' ', ''] })).toBe(2)
  })

  it('should_returnNull_when_theEntryHasNoPerSetReps', () => {
    expect(missingRepsSet({})).toBeNull()
  })
})
