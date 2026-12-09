import { beforeEach, describe, expect, it, vi } from 'vitest'
import 'fake-indexeddb/auto'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { TOUCH_MIN_CLASS } from '../components/ui/touch'
import { db } from '../db/schema'
import ExercisesPage from './ExercisesPage'

const row = (id: string, data: Record<string, unknown>) => ({
  id, version: 0, updatedAt: '2026-08-28T10:00:00Z', deletedAt: null, clientUpdatedAt: null, data,
})

const session = (id: string, performedOn: string, exerciseIds: string[]) => row(id, {
  performedOn, status: 'COMPLETED', placeId: null, routineId: null,
  exercises: exerciseIds.map((exerciseId, orderIndex) => ({
    id: `${id}-${orderIndex}`, exerciseId, orderIndex, kind: 'STRENGTH', bodyweight: false, sets: [],
  })),
})

beforeEach(async () => {
  await db.exercises.clear()
  await db.workoutSessions.clear()
  await db.exercises.bulkPut([
    row('a', { name: 'Barbell Squat', equipment: 'barbell', primaryMuscles: ['quadriceps'], category: 'strength', level: 'intermediate' }),
    row('b', { name: 'Cable Curl', equipment: 'cable', primaryMuscles: ['biceps'], category: 'strength', level: 'beginner' }),
    row('c', { name: 'Sled Drag', equipment: 'sled', primaryMuscles: ['hamstrings'], category: 'cardio', level: 'beginner', ownerId: 'user-1' }),
    // a server null arrives as an absent key
    row('d', { name: 'Mystery Move' }),
  ])
})

function renderPage() {
  return render(<MemoryRouter><ExercisesPage /></MemoryRouter>)
}

const list = () => screen.getByRole('list', { name: 'Exercises' })

describe('ExercisesPage', () => {
  it('should_listEveryMirroredExerciseWithEquipmentAndMuscle_when_nothingIsFiltered', async () => {
    // given / when
    renderPage()

    // then
    const squat = await screen.findByRole('link', { name: /Barbell Squat/ })
    expect(squat).toHaveAttribute('href', '/exercises/a')
    expect(squat).toHaveTextContent('barbell · quadriceps')
    expect(screen.getByRole('link', { name: /Cable Curl/ })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /Mystery Move/ })).toBeInTheDocument()
    expect(screen.getByText('All exercises')).toBeInTheDocument()
  })

  it('should_tagOnlyOwnedExercisesAsMine_when_theListRenders', async () => {
    // given / when
    renderPage()
    await screen.findByRole('link', { name: /Barbell Squat/ })

    // then
    expect(within(screen.getByRole('link', { name: /Sled Drag/ })).getByText('Mine')).toBeInTheDocument()
    expect(within(screen.getByRole('link', { name: /Barbell Squat/ })).queryByText('Mine')).not.toBeInTheDocument()
  })

  it('should_narrowTheListAndCountMatches_when_theUserTypesASearch', async () => {
    // given
    renderPage()
    await screen.findByRole('link', { name: /Barbell Squat/ })

    // when
    await userEvent.type(screen.getByLabelText('Search exercises'), 'curl')

    // then
    expect(await screen.findByText('1 match')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /Cable Curl/ })).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: /Barbell Squat/ })).not.toBeInTheDocument()
  })

  it('should_offerOnlyEquipmentValuesPresentOnTheDevice_when_theChipsRender', async () => {
    // given / when
    renderPage()
    await screen.findByRole('link', { name: /Barbell Squat/ })

    // then
    const chips = within(screen.getByRole('group', { name: 'Filters' }))
    expect(chips.getAllByRole('button').map((b) => b.textContent)).toEqual([
      'Mine', 'barbell', 'cable', 'sled', 'Muscle ▾', 'More ▾',
    ])
    for (const chip of chips.getAllByRole('button')) {
      for (const token of TOUCH_MIN_CLASS.split(' ')) expect(chip).toHaveClass(token)
    }
  })

  it('should_filterByEquipmentAndToggleItOff_when_aChipIsPressed', async () => {
    // given
    renderPage()
    await screen.findByRole('link', { name: /Barbell Squat/ })

    // when
    await userEvent.click(screen.getByRole('button', { name: 'cable' }))

    // then
    expect(screen.getByRole('button', { name: 'cable' })).toHaveAttribute('aria-pressed', 'true')
    expect(await screen.findByText('1 match')).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: /Barbell Squat/ })).not.toBeInTheDocument()

    // when: pressed again, the filter is gone
    await userEvent.click(screen.getByRole('button', { name: 'cable' }))
    expect(await screen.findByRole('link', { name: /Barbell Squat/ })).toBeInTheDocument()
  })

  it('should_showOnlyOwnedExercises_when_theMineChipIsPressed', async () => {
    // given
    renderPage()
    await screen.findByRole('link', { name: /Barbell Squat/ })

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Mine' }))

    // then
    expect(await screen.findByText('1 match')).toBeInTheDocument()
    expect(within(list()).getByRole('link', { name: /Sled Drag/ })).toBeInTheDocument()
  })

  it('should_filterByMuscleFromASheet_when_aMuscleIsChosen', async () => {
    // given
    renderPage()
    await screen.findByRole('link', { name: /Barbell Squat/ })

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Muscle ▾' }))
    const sheet = await screen.findByRole('dialog', { name: 'Muscle' })
    expect(within(sheet).getAllByRole('button').map((b) => b.textContent)).toEqual(
      expect.arrayContaining(['Any', 'biceps', 'hamstrings', 'quadriceps']),
    )
    await userEvent.click(within(sheet).getByRole('button', { name: 'biceps' }))

    // then: the sheet closes, the chip names the muscle and the list narrows
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(await screen.findByRole('button', { name: 'biceps ▾' })).toHaveAttribute('aria-pressed', 'true')
    expect(await screen.findByText('1 match')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /Cable Curl/ })).toBeInTheDocument()
  })

  it('should_filterByCategoryAndLevelFromTheMoreSheet_when_valuesAreChosen', async () => {
    // given
    renderPage()
    await screen.findByRole('link', { name: /Barbell Squat/ })

    // when
    await userEvent.click(screen.getByRole('button', { name: 'More ▾' }))
    const sheet = await screen.findByRole('dialog', { name: 'More filters' })
    await userEvent.click(within(sheet).getByRole('button', { name: 'cardio' }))
    await userEvent.click(within(sheet).getByRole('button', { name: 'beginner' }))
    await userEvent.click(within(sheet).getByRole('button', { name: 'Show exercises' }))

    // then
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(await screen.findByText('1 match')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /Sled Drag/ })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'More ▾' })).toHaveAttribute('aria-pressed', 'true')
  })

  it('should_showTheFiveMostRecentlyUsedExercisesOnlyWhenIdle_when_sessionsExist', async () => {
    // given
    await db.workoutSessions.bulkPut([
      session('s1', '2026-10-01', ['a', 'b']),
      session('s2', '2026-10-05', ['c']),
    ])
    renderPage()

    // when
    const recent = await screen.findByRole('region', { name: 'Recently used' })

    // then: newest session first
    expect(within(recent).getAllByRole('link').map((l) => l.textContent)).toEqual(['Sled Drag', 'Barbell Squat', 'Cable Curl'])
    expect(within(recent).getByRole('link', { name: 'Sled Drag' })).toHaveAttribute('href', '/exercises/c')

    // when: a search starts
    await userEvent.type(screen.getByLabelText('Search exercises'), 'sq')

    // then
    await screen.findByText('1 match')
    expect(screen.queryByRole('region', { name: 'Recently used' })).not.toBeInTheDocument()
  })

  it('should_rankShorterNameFirstThenUsedFirst_when_theUserSearches', async () => {
    // given: "Barbell Full Squat" is the longer name
    await db.exercises.put(row('e', { name: 'Barbell Full Squat', equipment: 'barbell', primaryMuscles: ['quadriceps'] }))
    renderPage()
    await screen.findByRole('link', { name: /Barbell Squat/ })

    // when
    await userEvent.type(screen.getByLabelText('Search exercises'), 'squat')

    // then
    await screen.findByText('2 matches')
    expect(within(list()).getAllByRole('link').map((l) => l.textContent?.slice(0, 18))).toEqual(['Barbell Squatbarbe', 'Barbell Full Squat'])

    // when: the longer one has been logged
    await db.workoutSessions.put(session('s1', '2026-10-01', ['e']))

    // then
    await vi.waitFor(() => expect(within(list()).getAllByRole('link')[0]).toHaveTextContent(/^Barbell Full Squat/))
  })

  it('should_hideRecentlyUsed_when_aFilterChipIsActive', async () => {
    // given
    await db.workoutSessions.put(session('s1', '2026-10-01', ['a']))
    renderPage()
    await screen.findByRole('region', { name: 'Recently used' })

    // when
    await userEvent.click(screen.getByRole('button', { name: 'cable' }))

    // then
    await screen.findByText('1 match')
    expect(screen.queryByRole('region', { name: 'Recently used' })).not.toBeInTheDocument()
  })

  it('should_showNoRecentlyUsed_when_noSessionIsMirrored', async () => {
    // given / when
    renderPage()
    await screen.findByRole('link', { name: /Barbell Squat/ })

    // then
    expect(screen.queryByRole('region', { name: 'Recently used' })).not.toBeInTheDocument()
  })

  it('should_linkNewToTheEditor_when_thePageRenders', async () => {
    // given / when
    renderPage()

    // then
    expect(await screen.findByRole('link', { name: 'New' })).toHaveAttribute('href', '/exercises/new')
  })

  it('should_showLoadingRatherThanNoMatches_when_theQueryHasNotResolvedYet', () => {
    // given / when: useLiveQuery returns undefined on the first render, which is a different
    // state from a resolved empty result.
    renderPage()

    // then: asserted synchronously, before the IndexedDB read can resolve.
    expect(screen.getByText('Loading…')).toBeInTheDocument()
    expect(screen.queryByText(/No exercises match/)).not.toBeInTheDocument()
  })

  it('should_sayNothingMatchesAndClearFilters_when_theFilterResolvesToNoRows', async () => {
    // given
    renderPage()
    await screen.findByRole('link', { name: /Barbell Squat/ })

    // when
    await userEvent.type(screen.getByLabelText('Search exercises'), 'zzzz')

    // then: resolved and empty, which is not the same as still loading.
    expect(await screen.findByText(/No exercises match/)).toBeInTheDocument()

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Clear filters' }))

    // then
    expect(await screen.findByRole('link', { name: /Barbell Squat/ })).toBeInTheDocument()
    expect(screen.getByLabelText('Search exercises')).toHaveValue('')
  })
})
