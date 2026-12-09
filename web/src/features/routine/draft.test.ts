import { beforeEach, describe, expect, it, vi } from 'vitest'
import { clearRoutineDraft, draftSignature, readRoutineDraft, routineDraftKey, writeRoutineDraft } from './draft'
import type { RoutineDraft } from './writes'

const values: RoutineDraft = { name: 'Pull', description: 'Back', placeId: 'place', archived: true, exercises: [
  { id: 'e1', exerciseId: 'x1', orderIndex: 0, supersetGroup: 'g', kind: 'HOLD', targetSets: 3, targetDurationSeconds: 45, targetRestSeconds: 0, note: 'Pause', bodyweight: false },
  { id: 'e2', exerciseId: null, customName: 'Carry', orderIndex: 1, supersetGroup: 'g', targetReps: '6-8' },
] }
beforeEach(() => localStorage.clear())
describe('routine device draft', () => {
  it('round-trips all authored fields, version, superset keys and absent-versus-false bodyweight', () => {
    writeRoutineDraft('r1', { values, basedOnVersion: 3 })
    const restored = readRoutineDraft('r1')
    expect(restored).toEqual({ values, basedOnVersion: 3 })
    expect(restored?.values.exercises[0]?.bodyweight).toBe(false)
    expect(restored?.values.exercises[1]).not.toHaveProperty('bodyweight')
    clearRoutineDraft('r1')
    expect(readRoutineDraft('r1')).toBeNull()
  })
  it('round-trips targetWeightKg on routine exercises', () => {
    const draft: RoutineDraft = {
      name: 'Push',
      exercises: [
        { id: 'e1', exerciseId: 'x1', orderIndex: 0, supersetGroup: null, targetWeightKg: 61.23 },
      ],
    }
    writeRoutineDraft('r-weight', { values: draft, basedOnVersion: 1 })
    const restored = readRoutineDraft('r-weight')
    expect(restored?.values.exercises[0]?.targetWeightKg).toBe(61.23)
  })
  it('round-trips per-set targets on routine exercises', () => {
    const draft = {
      name: 'Pyramid',
      exercises: [{ id: 'e1', exerciseId: 'x1', orderIndex: 0, supersetGroup: null,
        targetSets: 3, targetSetReps: ['12', '10', '8'], targetSetWeightsKg: [60, null, 80] }],
    } as RoutineDraft
    writeRoutineDraft('r-per-set', { values: draft, basedOnVersion: 1 })
    expect(readRoutineDraft('r-per-set')?.values.exercises[0]).toMatchObject({
      targetSetReps: ['12', '10', '8'], targetSetWeightsKg: [60, null, 80],
    })
  })
  it.each(['{', '{"values":{}}', '{"values":{"name":"x","exercises":[null]},"basedOnVersion":3}', '{"values":{"name":"x","exercises":[]},"basedOnVersion":-1}'])('ignores malformed storage %s', (raw) => {
    localStorage.setItem(routineDraftKey('r1'), raw)
    expect(readRoutineDraft('r1')).toBeNull()
  })
  it('normalizes untouched empty controls while distinguishing bodyweight absence from false', () => {
    const empty: RoutineDraft = { name: '', exercises: [{ id: 'e', exerciseId: 'x', orderIndex: 0, supersetGroup: null }] }
    expect(draftSignature({ ...empty, description: '', archived: false, placeId: '', exercises: [{ ...empty.exercises[0]!, targetSets: NaN, note: '', targetReps: '' }] })).toBe(draftSignature(empty))
    expect(draftSignature({ ...empty, exercises: [{ ...empty.exercises[0]!, bodyweight: false }] })).not.toBe(draftSignature(empty))
  })
  it('compares values rather than JSON key order or server-omitted references', () => {
    const omitted = { name: 'Pull', exercises: [{ id: 'e', orderIndex: 0 }] } as RoutineDraft
    const explicit: RoutineDraft = { exercises: [{ orderIndex: 0, supersetGroup: null, exerciseId: null, id: 'e' }], name: 'Pull' }
    expect(draftSignature(omitted)).toBe(draftSignature(explicit))
  })
  it('tolerates blocked storage on every operation', () => {
    const get = vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => { throw new Error('blocked') })
    const set = vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => { throw new Error('blocked') })
    const remove = vi.spyOn(Storage.prototype, 'removeItem').mockImplementation(() => { throw new Error('blocked') })
    expect(readRoutineDraft('r1')).toBeNull()
    expect(() => writeRoutineDraft('r1', { values, basedOnVersion: 3 })).not.toThrow()
    expect(() => clearRoutineDraft('r1')).not.toThrow()
    get.mockRestore(); set.mockRestore(); remove.mockRestore()
  })
})
