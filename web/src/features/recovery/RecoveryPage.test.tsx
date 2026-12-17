import { fireEvent, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { beforeEach, expect, it, vi } from 'vitest'
import { AuthenticatedRoutes } from '../../App'
import { db, type MirroredRow } from '../../db/schema'
import { renderWithQuery } from '../../test-utils/query'
import { TOUCH_MIN_CLASS } from '../../components/ui/touch'
import { CANONICAL_MUSCLES, muscleLabel } from '../balance/muscles'

const row = (id: string, data: MirroredRow['data']): MirroredRow => ({
  id, data, version: 1, updatedAt: '', deletedAt: null, clientUpdatedAt: null,
})

beforeEach(async () => {
  await Promise.all([db.workoutSessions.clear(), db.exercises.clear(), db.meta.clear()])
})

function openRecovery() {
  return renderWithQuery(<MemoryRouter initialEntries={['/stats/recovery']}><AuthenticatedRoutes /></MemoryRouter>)
}

it('should_renderTheRecoveryDetailFromTheMirror_when_openingItsStatsRoute', async () => {
  // given
  const completedAt = new Date(Date.now() - 30 * 3_600_000).toISOString()
  await db.exercises.put(row('press', { primaryMuscles: ['chest'] }))
  const workSets = Array.from({ length: 4 }, () => ({ setType: 'WORKING', completed: true, rir: 1, weightKg: 210, reps: 5 }))
  await db.workoutSessions.put(row('session', {
    status: 'COMPLETED', performedOn: completedAt.slice(0, 10), completedAt,
    exercises: [{ exerciseId: 'press', sets: [...workSets, { ...workSets[0], weightKg: -50 }] }],
  }))
  const fetch = vi.spyOn(window, 'fetch')

  // when
  openRecovery()

  // then
  expect(screen.getByRole('heading', { name: 'Recovery', level: 1 })).toBeVisible()
  expect(screen.getByRole('status', { name: 'Loading recovery' })).toBeInTheDocument()
  const list = await screen.findByRole('list', { name: 'Muscles' })
  const rows = within(list).getAllByRole('button')
  expect(rows).toHaveLength(17)
  expect(rows[0]).toHaveAccessibleName(/^Abdominals/)
  expect(rows[16]).toHaveAccessibleName(/^Triceps/)
  const chest = within(list).getByRole('button', { name: /^Chest/ })
  expect(chest).toHaveTextContent('Recovering')
  expect(chest).toHaveTextContent('Last trained 30 h ago')
  expect(chest).toHaveTextContent('4.2 t')
  expect(chest).toHaveTextContent('5 hard sets')
  expect(within(list).getByRole('button', { name: /^Neck/ })).toHaveTextContent('Not trained yet')
  expect(screen.getByRole('link', { name: /Stats/ })).toHaveAttribute('href', '/stats')
  expect(fetch).not.toHaveBeenCalled()
  fetch.mockRestore()
})

it('should_focusAndScrollToTheMatchingMuscle_when_usingEitherViewOfTheBodyMap', async () => {
  // given
  const user = userEvent.setup()
  openRecovery()
  const map = await screen.findByRole('region', { name: 'Muscle recovery map' })
  const list = screen.getByRole('list', { name: 'Muscles' })
  const front = within(map).getByRole('group', { name: 'Front' })
  const back = within(map).getByRole('group', { name: 'Back' })
  const name = (button: HTMLElement) => button.getAttribute('aria-label')?.split(':')[0]
  const regions = [...new Set(within(map).getAllByRole('button').map(name))].sort()
  expect(regions).toEqual(CANONICAL_MUSCLES.map(muscleLabel).sort())

  const biceps = within(list).getByRole('button', { name: /^Biceps/ })
  const traps = within(list).getByRole('button', { name: /^Traps/ })
  const bicepsScroll = vi.fn()
  const trapsScroll = vi.fn()
  biceps.scrollIntoView = bicepsScroll
  traps.scrollIntoView = trapsScroll

  // when: a precise tap on the front illustration, then a native keyboard activation on the back
  const frontPatch = front.querySelector('[data-region="biceps"] path')
  expect(frontPatch).not.toBeNull()
  fireEvent.click(frontPatch!)

  // then
  expect(biceps).toHaveAttribute('aria-pressed', 'true')
  expect(biceps).toHaveFocus()
  expect(bicepsScroll).toHaveBeenCalledWith({ block: 'center', inline: 'nearest' })

  const trapsTarget = within(back).getByRole('button', { name: 'Traps: Recovered' })
  expect(trapsTarget).toHaveClass(TOUCH_MIN_CLASS)
  trapsTarget.focus()
  await user.keyboard('[Space]')

  expect(traps).toHaveAttribute('aria-pressed', 'true')
  expect(traps).toHaveFocus()
  expect(trapsScroll).toHaveBeenCalledWith({ block: 'center', inline: 'nearest' })
  expect(biceps).toHaveAttribute('aria-pressed', 'false')

  // A row is an equivalent control; it also highlights the corresponding map target.
  const calves = within(list).getByRole('button', { name: /^Calves/ })
  await user.click(calves)
  expect(within(front).getByRole('button', { name: 'Calves: Recovered' })).toHaveAttribute('aria-pressed', 'true')
  expect(within(back).getByRole('button', { name: 'Calves: Recovered' })).toHaveAttribute('aria-pressed', 'true')
  expect(within(map).getByRole('status')).toHaveTextContent('Calves · Recovered')
})
