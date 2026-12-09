import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { db } from '../../db/schema'
import { EMPTY_CRITERIA, type SessionCriteria } from '../../features/session/history'
import SessionFilters from './SessionFilters'

const ROUTINE_ID = '018f0000-0000-7000-8000-0000000000a1'
const PLACE_ID = '018f0000-0000-7000-8000-0000000000d2'

beforeEach(async () => {
  await db.routines.clear()
  await db.places.clear()
  await db.routines.put({
    id: ROUTINE_ID,
    version: 1,
    updatedAt: '2026-06-01T10:00:00Z',
    deletedAt: null,
    clientUpdatedAt: null,
    data: { id: ROUTINE_ID, name: 'Push A', exercises: [] },
  })
  await db.places.put({
    id: PLACE_ID,
    version: 1,
    updatedAt: '2026-06-01T10:00:00Z',
    deletedAt: null,
    clientUpdatedAt: null,
    data: { name: 'Iron Vault', archived: false },
  })
})

const renderFilters = (criteria: SessionCriteria = EMPTY_CRITERIA) => {
  const onChange = vi.fn()
  render(<SessionFilters criteria={criteria} onChange={onChange} />)
  return onChange
}

describe('SessionFilters', () => {
  it('should_emitTheDate_when_fromIsTyped', async () => {
    // given
    const onChange = renderFilters()

    // when
    await userEvent.type(screen.getByLabelText('From'), '2026-06-15')

    // then
    expect(onChange).toHaveBeenLastCalledWith({ ...EMPTY_CRITERIA, from: '2026-06-15' })
  })

  it('should_emitThePlaceId_when_oneIsChosen', async () => {
    // given: the field is a real picker (Task 12) backed by usePlaces(), not a raw-id text input
    const onChange = renderFilters()
    await screen.findByRole('option', { name: 'Iron Vault' })

    // when
    await userEvent.selectOptions(screen.getByLabelText('Place'), PLACE_ID)

    // then
    expect(onChange).toHaveBeenLastCalledWith({ ...EMPTY_CRITERIA, placeId: PLACE_ID })
  })

  it('should_emitNull_when_thePlaceIsClearedBackToAny', async () => {
    // given: a criteria that already filters
    const onChange = renderFilters({ ...EMPTY_CRITERIA, placeId: PLACE_ID })
    await screen.findByRole('option', { name: 'Iron Vault' })

    // when
    await userEvent.selectOptions(screen.getByLabelText('Place'), 'Any place')

    // then: an empty selection means "not filtering", not "sessions with no place"
    expect(onChange).toHaveBeenLastCalledWith({ ...EMPTY_CRITERIA, placeId: null })
  })

  it('should_resolveTheNameOfAnArchivedPlace_when_criteriaAlreadyFiltersByOne', async () => {
    // RULING 3, behaviour 1: a history filter already set to an archived place must still show
    // that place's name — the user set this filter before the place was archived, and the filter
    // must remain legible, not blank out or show a raw id.
    const archivedId = '018f0000-0000-7000-8000-0000000000d9'
    await db.places.put({
      id: archivedId,
      version: 1,
      updatedAt: '2026-06-01T10:00:00Z',
      deletedAt: null,
      clientUpdatedAt: null,
      data: { name: 'Old Gym', archived: true },
    })

    // when
    renderFilters({ ...EMPTY_CRITERIA, placeId: archivedId })

    // then
    expect(await screen.findByText('Old Gym (archived)')).toBeInTheDocument()
  })

  it('should_listMirroredRoutinesByName_when_choosingARoutine', async () => {
    // given / when
    renderFilters()

    // then
    expect(await screen.findByRole('option', { name: 'Push A' })).toBeInTheDocument()
  })

  it('should_emitNull_when_theRoutineIsClearedBackToAny', async () => {
    // given: a criteria that already filters by routine
    const onChange = renderFilters({ ...EMPTY_CRITERIA, routineId: ROUTINE_ID })
    await screen.findByRole('option', { name: 'Push A' })

    // when
    await userEvent.selectOptions(screen.getByLabelText('Routine'), '')

    // then: the empty option means "not filtering", not "sessions with no routine"
    expect(onChange).toHaveBeenLastCalledWith({ ...EMPTY_CRITERIA, routineId: null })
  })

  it('should_emitACatalogueFilter_when_anExerciseIsPickedFromTheCatalogue', async () => {
    // given: the picker is the same control the session screen uses
    await db.exercises.clear()
    await db.exercises.put({
      id: '018f0000-0000-7000-8000-0000000000b1',
      version: 1,
      updatedAt: '2026-06-01T10:00:00Z',
      deletedAt: null,
      clientUpdatedAt: null,
      data: { id: '018f0000-0000-7000-8000-0000000000b1', name: 'Bench Press' },
    })
    const onChange = renderFilters()

    // when
    await userEvent.type(screen.getByLabelText('Exercise'), 'Bench')
    await userEvent.click(await screen.findByRole('button', { name: 'Bench Press' }))

    // then: the display name is dropped — it cannot round-trip through a URL
    expect(onChange).toHaveBeenLastCalledWith({
      ...EMPTY_CRITERIA,
      exercise: { kind: 'catalogue', exerciseId: '018f0000-0000-7000-8000-0000000000b1' },
    })
  })

  it('should_resetEveryDimension_when_clearIsPressed', async () => {
    // given
    const onChange = renderFilters({
      from: '2026-01-01',
      to: '2026-12-31',
      placeId: PLACE_ID,
      routineId: ROUTINE_ID,
      exercise: { kind: 'custom', customName: 'Squat' },
    })

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Clear filters' }))

    // then
    expect(onChange).toHaveBeenLastCalledWith(EMPTY_CRITERIA)
  })

  it('should_notOfferClear_when_nothingIsFiltered', () => {
    // given / when
    renderFilters()

    // then: a control that would do nothing is not shown
    expect(screen.queryByRole('button', { name: 'Clear filters' })).not.toBeInTheDocument()
  })
})
