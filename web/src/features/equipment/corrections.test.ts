import { beforeEach, describe, expect, it } from 'vitest'
import { missingToday, missingTodayFor, restoreToday, withAddition, withExclusion, withNativeAddition, withNativeExclusion } from './corrections'
import { unreadKinds, type NativeRackEntry, type RackEntry } from './model'

beforeEach(() => localStorage.clear())

describe('missingToday', () => {
  it('should_rememberAcrossAReload_when_aWeightIsMarkedForThisSession', () => {
    // given / when: localStorage is the real jsdom-provided store, standing in for the browser's
    // — writing through it and reading it back is exactly what a reload does
    missingToday(localStorage, 'sess-1', 20)

    // then: survives a reload, because localStorage does
    expect(missingTodayFor(localStorage, 'sess-1')).toEqual([20])
  })

  it('should_notLeakIntoAnotherSession_when_aDifferentSessionAsks', () => {
    // given: "missing today" is a fact about one afternoon, not about the gym
    missingToday(localStorage, 'sess-1', 20)

    // when / then
    expect(missingTodayFor(localStorage, 'sess-2')).toEqual([])
  })

  it('should_notDuplicateTheSameWeight_when_markedTwice', () => {
    // given
    missingToday(localStorage, 'sess-1', 20)

    // when
    missingToday(localStorage, 'sess-1', 20)

    // then
    expect(missingTodayFor(localStorage, 'sess-1')).toEqual([20])
  })

  it('should_degradeToANoOp_when_theStoreThrowsOnWrite', () => {
    // given: a private window or blocked site data makes the accessor itself throw
    const storage: Storage = {
      length: 0,
      clear: () => undefined,
      key: () => null,
      getItem: () => null,
      removeItem: () => undefined,
      setItem: () => {
        throw new Error('storage blocked')
      },
    }

    // when / then: a failed correction must never break logging a set
    expect(() => missingToday(storage, 'sess-1', 20)).not.toThrow()
  })

  it('should_answerEmpty_when_theStoreThrowsOnRead', () => {
    // given
    const storage: Storage = {
      length: 0,
      clear: () => undefined,
      key: () => null,
      getItem: () => {
        throw new Error('storage blocked')
      },
      removeItem: () => undefined,
      setItem: () => undefined,
    }

    // when / then: the chip stays, rather than the screen crashing
    expect(missingTodayFor(storage, 'sess-1')).toEqual([])
  })
})

describe('withExclusion', () => {
  it('should_createADescribedEntry_when_thePlaceHadNoRackAtAll', () => {
    // given: the "without opening settings" clause taken literally — marking "never here" at an
    // inferred place is what describes it
    const entries = withExclusion([], 'BARBELL', 47.5)

    // then
    expect(entries).toHaveLength(1)
    expect(entries[0]).toMatchObject({ kind: 'BARBELL', mode: 'PLENTIFUL', exclusions: [47.5] })
  })

  it('should_addToTheExistingEntry_when_thatKindIsAlreadyDescribed', () => {
    // given
    const start = withExclusion([], 'BARBELL', 47.5)

    // when
    const entries = withExclusion(start, 'BARBELL', 52.5)

    // then
    expect(entries[0]!.exclusions).toEqual([47.5, 52.5])
  })

  it('should_notMutateTheInput_when_anExclusionIsAdded', () => {
    // given: CLAUDE.md's immutability rule — new objects, never mutation in place
    const start = withExclusion([], 'BARBELL', 47.5)
    const before = JSON.stringify(start)

    // when
    withExclusion(start, 'BARBELL', 52.5)

    // then
    expect(JSON.stringify(start)).toBe(before)
  })
})

describe('withAddition', () => {
  it('should_recordAStray_when_aWeightIsOffTheStep', () => {
    // given: "a 35 in a 2 kg ladder"
    // when
    const entries = withAddition([], 'FIXED_DUMBBELL', 35)

    // then
    expect(entries[0]!.additions).toEqual([35])
  })

  it('should_notMutateTheInput_when_anAdditionIsAdded', () => {
    // given: immutability applies symmetrically to additions, not just exclusions
    const start = withAddition([], 'FIXED_DUMBBELL', 35)
    const before = JSON.stringify(start)

    // when
    withAddition(start, 'FIXED_DUMBBELL', 40)

    // then
    expect(JSON.stringify(start)).toBe(before)
  })
})

describe('restoreToday', () => {
  it('should_restoreOnlyThatWeightInThatSession_when_hiddenWeightsExist', () => {
    missingToday(localStorage, 'sess-1', 22)
    missingToday(localStorage, 'sess-1', 24)
    missingToday(localStorage, 'sess-2', 22)
    restoreToday(localStorage, 'sess-1', 22)
    expect(missingTodayFor(localStorage, 'sess-1')).toEqual([24])
    expect(missingTodayFor(localStorage, 'sess-2')).toEqual([22])
    restoreToday(localStorage, 'sess-1', 24)
    expect(missingTodayFor(localStorage, 'sess-1')).toEqual([])
  })

  it('should_notThrow_when_storageIsBlocked', () => {
    const storage = { getItem: () => { throw new Error('blocked') }, setItem: () => { throw new Error('blocked') } } as unknown as Storage
    expect(() => restoreToday(storage, 'sess-1', 22)).not.toThrow()
  })
})

describe('corrections on a native entry (sub-project 46b)', () => {
  it('should_leaveANativeEntryUnchanged_when_aKgCorrectionIsRecorded', () => {
    const lb = { kind: 'BARBELL', mode: 'COUNT' as const, unit: 'lb' as const, base: 45, implementCount: 1,
      step: null, min: null, max: null, plates: [], additions: [], exclusions: [] }

    expect(withExclusion([lb], 'BARBELL', 20)).toEqual([lb])
    expect(withAddition([lb], 'BARBELL', 20)).toEqual([lb])
  })
})


const native = (unit: 'kg' | 'lb', over: Partial<NativeRackEntry> = {}): NativeRackEntry => ({
  kind: 'BARBELL', mode: 'COUNT', unit, base: unit === 'lb' ? 45 : 20, implementCount: 1,
  step: null, min: null, max: null, plates: [], additions: [], exclusions: [], ...over,
})
const legacy = (): RackEntry => ({
  kind: 'BARBELL', mode: 'PLENTIFUL', baseKg: 20, implementCount: 1,
  stepKg: null, minKg: null, maxKg: null, plates: [], additions: [], exclusions: [],
})

describe('native corrections (sub-project 46b task 13)', () => {
  it('should_changeOnlyTheSelectedUnitEntry_when_bothUnitsExistForAKind', () => {
    const entries = [native('kg'), native('lb')]
    const out = withExclusion(entries, 'BARBELL', 61.23, { unit: 'lb' })
    expect(out[0]).toEqual(entries[0])
    expect(out[1]).toMatchObject({ unit: 'lb', exclusions: [135] })
    const kgOut = withAddition(entries, 'BARBELL', 22.5, { unit: 'kg' })
    expect(kgOut[0]).toMatchObject({ unit: 'kg', additions: [22.5] })
    expect(kgOut[1]).toEqual(entries[1])
  })

  it('should_storeTheExactNativeRung_when_aGeneratedKgLoadIsCorrected', () => {
    // 135 lb is stored as 61.23 kg; the correction must be 135, not 61.23 / 134.99 lb.
    const out = withAddition([native('lb')], 'BARBELL', 61.23, { unit: 'lb' })
    expect(out[0]).toMatchObject({ additions: [135] })
  })

  it('should_refuseALoadThatIsNoNativeRung_when_aTypedKgLoadIsCorrected', () => {
    const entries = [native('lb')]
    expect(withAddition(entries, 'BARBELL', 61.2, { unit: 'lb' })).toEqual(entries)
    expect(withExclusion(entries, 'BARBELL', 61.2, { unit: 'lb' })).toEqual(entries)
  })

  it('should_removeTheChipAfterRoundTrip_when_aNativeLoadIsExcludedThenListed', async () => {
    const { chipsFor } = await import('./chips')
    const observed = { sessions: 3, rangeKg: [61.23, 61.23] as [number, number], smallestJumpKg: 2.27 }
    const rack = withExclusion([native('lb', { mode: 'PLENTIFUL', step: 5 })], 'BARBELL', 61.23, { unit: 'lb' })[0]!
    const chips = chipsFor({ observed: observed as never, rack, currentKg: null, excludedToday: [] })
    expect(chips.some((chip) => chip.weightKg === 61.23 && chip.state === 'REACHABLE')).toBe(false)
  })

  it('should_refuseAndKeepEntries_when_aSameKindEntryIsUnreadable', () => {
    const stored = [{ kind: 'BARBELL', mode: 'PLENTIFUL', baseKg: 'x' }, native('lb')]
    const entries = [native('lb')]
    const unread = unreadKinds(stored)
    expect(unread).toEqual(['BARBELL'])
    expect(withAddition(entries, 'BARBELL', 61.23, { unit: 'lb', unread })).toEqual(entries)
    // another kind stays editable
    const out = withExclusion(entries, 'FIXED_DUMBBELL', 20, { unread })
    expect(out).toHaveLength(2)
  })

  it('should_neverCreateAnEntry_when_theKindExistsInAnotherUnit', () => {
    const entries = [native('lb')]
    expect(withAddition(entries, 'BARBELL', 20, { unit: 'kg' })).toEqual(entries)
  })

  it('should_refuse_when_legacyAndNativeKgShareAnIdentity', () => {
    const entries = [legacy(), native('kg')]
    expect(withAddition(entries, 'BARBELL', 22.5, { unit: 'kg' })).toEqual(entries)
  })

  it('should_acceptTheNativeMaximumAndRejectAboveIt_when_aNativeValueIsCorrected', () => {
    for (const unit of ['kg', 'lb'] as const) {
      const entries = [native(unit)]
      expect(withNativeAddition(entries, 'BARBELL', unit, 100000)[0]).toMatchObject({ additions: [100000] })
      expect(withNativeExclusion(entries, 'BARBELL', unit, 100000)[0]).toMatchObject({ exclusions: [100000] })
      expect(withNativeAddition(entries, 'BARBELL', unit, 100000.1)).toEqual(entries)
      expect(withNativeExclusion(entries, 'BARBELL', unit, 100000.1)).toEqual(entries)
    }
  })

  it('should_keepLegacyBoundsUnchanged_when_aLegacyKgIsCorrected', () => {
    expect(withAddition([legacy()], 'BARBELL', 123456.7)[0]!.additions).toEqual([123456.7])
  })

  it('should_refuseAKgLoadOutsideTheSessionDomain_when_correctedNatively', () => {
    const entries = [native('kg')]
    expect(withAddition(entries, 'BARBELL', 9999.995, { unit: 'kg' })).toEqual(entries)
    expect(withAddition(entries, 'BARBELL', 9999.99, { unit: 'kg' })[0]).toMatchObject({ additions: [9999.99] })
  })

  it('should_keepMissingTodayInKgAcrossAnAccountUnitSwitch', () => {
    missingToday(localStorage, 'sess-u', 61.23)
    expect(missingTodayFor(localStorage, 'sess-u')).toEqual([61.23])
  })
})
