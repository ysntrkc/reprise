import { beforeEach, describe, expect, it } from 'vitest'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router'
import { db } from '../db/schema'
import { setWeightUnit } from '../theme/preferences'
import { writeRoutineDraft } from '../features/routine/draft'
import type { RoutineExerciseDraft } from '../features/routine/writes'
import RoutineEditorPage from './RoutineEditorPage'

type Entry = Partial<RoutineExerciseDraft>

async function seed(entry: Entry) {
  await db.exercises.put({ id: 'x0', version: 1, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: { name: 'Bench' } })
  await db.routines.put({ id: 'r1', version: 3, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: { name: 'Push', exercises: [
    { id: 'e0', exerciseId: 'x0', orderIndex: 0, kind: 'STRENGTH', supersetGroup: null, ...entry },
  ] } })
}
function open(path = '/routines/r1') {
  return render(<MemoryRouter initialEntries={[path]}><Routes>
    <Route path="/routines/:id" element={<RoutineEditorPage />} />
    <Route path="/routines" element={<p>Today</p>} />
  </Routes></MemoryRouter>)
}
async function saved(): Promise<Entry> {
  await screen.findByText('Today')
  const queued = (await db.outbox.toArray())[0]!
  return (queued.payload as { exercises: Entry[] }).exercises[0]!
}
async function addBenchByName(user: ReturnType<typeof userEvent.setup>) {
  open('/routines/new')
  await user.type(screen.getByLabelText('Name'), 'Push')
  await user.click(screen.getByRole('button', { name: '+ Add exercise' }))
  await user.type(screen.getByLabelText('Search exercises'), 'Bench')
  await user.click(await screen.findByRole('button', { name: 'Add “Bench” by name' }))
}
const reps = (set: number) => screen.getByLabelText(`Set ${set} reps`)
const weight = (set: number) => screen.getByLabelText(`Set ${set} starting weight`)

beforeEach(async () => {
  localStorage.clear()
  await db.routines.clear()
  await db.exercises.clear()
  await db.outbox.clear()
})

describe('RoutineEditorPage — per-set targets', () => {
  it('should_fillEveryEmptyRowThenEditOneRow_when_repsAreTypedAndCommitted', async () => {
    // given: a new lift with three empty rows
    const user = userEvent.setup()
    await addBenchByName(user)
    expect(screen.queryByLabelText('Target sets')).not.toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Add set' }))
    await user.click(screen.getByRole('button', { name: 'Add set' }))

    // when: the first value is committed by blur, then one row changes on its own
    await user.type(reps(2), '10')
    await user.tab()
    expect([reps(1), reps(2), reps(3)].map((input) => (input as HTMLInputElement).value)).toEqual(['10', '10', '10'])
    await user.clear(reps(3))
    await user.type(reps(3), '8{Enter}')
    expect(screen.queryByText('Today')).not.toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then: a pyramid saves arrays with the count of its rows
    const entry = await saved()
    expect(entry).toMatchObject({ targetSets: 3, targetSetReps: ['10', '10', '8'] })
    expect(entry.targetReps).toBeUndefined()
  })

  it('should_storeKilogramsFromAPoundAccount_when_weightsAreTypedWithACommaDecimal', async () => {
    // given
    setWeightUnit('lb')
    const user = userEvent.setup()
    await addBenchByName(user)
    await user.click(screen.getByRole('button', { name: 'Add set' }))
    await user.click(screen.getByRole('button', { name: 'Add set' }))

    // when
    await user.type(weight(1), '135,5')
    await user.tab()
    expect((weight(3) as HTMLInputElement).value).toBe('135.5')
    await user.clear(weight(3))
    await user.type(weight(3), '175')
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then
    const entry = await saved()
    expect(entry).toMatchObject({ targetSets: 3, targetSetWeightsKg: [61.46, 61.46, 79.38] })
    expect(entry.targetWeightKg).toBeUndefined()
  })

  it('should_saveTheUniformForm_when_everyRowIsEqual', async () => {
    // given
    const user = userEvent.setup()
    await addBenchByName(user)
    await user.click(screen.getByRole('button', { name: 'Add set' }))
    await user.click(screen.getByRole('button', { name: 'Add set' }))

    // when
    await user.type(reps(1), '10')
    await user.type(weight(1), '60')
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then
    const entry = await saved()
    expect(entry).toMatchObject({ targetSets: 3, targetReps: '10', targetWeightKg: 60 })
    expect(entry.targetSetReps).toBeUndefined()
    expect(entry.targetSetWeightsKg).toBeUndefined()
  })

  it('should_summariseAndExplainAPyramid_when_theEntryHasPerSetReps', async () => {
    // given
    await seed({ targetSets: 3, targetSetReps: ['12', '10', '8'], targetSetWeightsKg: [60, 70, 80] })
    const user = userEvent.setup()
    open()

    // when
    const row = await screen.findByRole('button', { name: /Edit Bench/ })
    expect(row).toHaveTextContent('12 / 10 / 8')
    await user.click(row)

    // then
    expect(screen.getByText("Pyramid: once every set reaches its own reps, each set's weight goes up one step.")).toBeInTheDocument()
    expect((weight(2) as HTMLInputElement).value).toBe('70')
  })

  it('should_blockSaveWithARowError_when_someSetsHaveNoReps', async () => {
    // given
    await seed({ targetSets: 3, targetSetReps: ['12', '10', '8'] })
    const user = userEvent.setup()
    open()
    await user.click(await screen.findByRole('button', { name: /Edit Bench/ }))

    // when
    await user.clear(reps(2))
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then: nothing is written and the draft keeps the edit
    expect(await screen.findByText('Give set 2 its reps, or clear them all')).toBeInTheDocument()
    expect(reps(2)).toHaveAttribute('aria-invalid', 'true')
    expect(screen.queryByText('Today')).not.toBeInTheDocument()
    expect(await db.outbox.count()).toBe(0)
    expect(localStorage.getItem('reprise.routineDraft.r1')).toContain('"12","","8"')
  })

  it.each(['10000', '-5', 'abc'])('should_storeNoWeightAndClearTheField_when_set2IsGiven_%s', async (typed) => {
    // given
    await seed({ targetSets: 2, targetReps: '5', targetSetWeightsKg: [60, null] })
    const user = userEvent.setup()
    open()
    await user.click(await screen.findByRole('button', { name: /Edit Bench/ }))

    // when: out of range or not a number, committed while set 1 still holds 60
    await user.clear(weight(2))
    await user.type(weight(2), typed)
    await user.tab()

    // then: the field says what was stored, and the save carries no weight for set 2
    expect((weight(2) as HTMLInputElement).value).toBe('')
    await user.click(screen.getByRole('button', { name: 'Save' }))
    expect(await saved()).toMatchObject({ targetSets: 2, targetSetWeightsKg: [60, null] })
  })

  it('should_shrinkTheArrays_when_aSetIsRemoved', async () => {
    // given
    await seed({ targetSets: 3, targetSetReps: ['12', '10', '8'], targetSetWeightsKg: [60, 70, 80] })
    const user = userEvent.setup()
    open()
    await user.click(await screen.findByRole('button', { name: /Edit Bench/ }))

    // when
    await user.click(screen.getByRole('button', { name: 'Remove set 1' }))
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then
    expect(await saved()).toMatchObject({ targetSets: 2, targetSetReps: ['10', '8'], targetSetWeightsKg: [70, 80] })
  })

  it('should_keepOneRow_when_onlyOneSetIsLeft', async () => {
    // given
    await seed({ targetSets: 1, targetReps: '5' })
    const user = userEvent.setup()
    open()

    // when
    await user.click(await screen.findByRole('button', { name: /Edit Bench/ }))

    // then
    expect(screen.getByRole('button', { name: 'Remove set 1' })).toBeDisabled()
  })

  it('should_keepThePerSetArrays_when_aStoredDraftIsRestored', async () => {
    // given
    await seed({ targetSets: 3, targetReps: '10' })
    writeRoutineDraft('r1', { basedOnVersion: 3, values: { name: 'Push', exercises: [
      { id: 'e0', exerciseId: 'x0', orderIndex: 0, kind: 'STRENGTH', supersetGroup: null, targetSets: 3, targetSetReps: ['12', '10', '8'], targetSetWeightsKg: [60, null, 80] },
    ] } })
    const user = userEvent.setup()
    open()

    // when
    const dialog = await screen.findByRole('dialog', { name: 'Restore unsaved changes?' })
    await user.click(within(dialog).getByRole('button', { name: 'Restore' }))
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then
    expect(await saved()).toMatchObject({ targetSets: 3, targetSetReps: ['12', '10', '8'], targetSetWeightsKg: [60, null, 80] })
  })

  it('should_clearBothArraysInStateAndDraft_when_theEntryLeavesStrength', async () => {
    // given
    await seed({ targetSets: 3, targetSetReps: ['12', '10', '8'], targetSetWeightsKg: [60, 70, 80] })
    const user = userEvent.setup()
    open()
    await user.click(await screen.findByRole('button', { name: /Edit Bench/ }))

    // when
    await user.click(within(screen.getByRole('group', { name: 'Logged as' })).getByRole('button', { name: 'Hold' }))

    // then
    expect(localStorage.getItem('reprise.routineDraft.r1')).not.toMatch(/targetSetReps|targetSetWeightsKg/)
    await user.click(screen.getByRole('button', { name: 'Save' }))
    const entry = await saved()
    expect(entry).toMatchObject({ kind: 'HOLD', targetSets: 3 })
    expect(entry.targetSetReps).toBeUndefined()
    expect(entry.targetSetWeightsKg).toBeUndefined()
  })

  it('should_leaveALegacyNullCountUnset_when_onlyTheNoteAndRepsChange', async () => {
    // given: no stored count, so composition takes it from history
    await seed({ targetReps: '10' })
    const user = userEvent.setup()
    open()
    await user.click(await screen.findByRole('button', { name: /Edit Bench/ }))

    // when
    await user.type(screen.getByLabelText('Exercise note'), 'Seat 4')
    await user.clear(reps(1))
    await user.type(reps(1), '8')
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then
    await waitFor(async () => expect(await db.outbox.count()).toBe(1))
    const entry = await saved()
    expect(entry).toMatchObject({ targetReps: '8', note: 'Seat 4' })
    expect(entry.targetSets).toBeUndefined()
  })
})
