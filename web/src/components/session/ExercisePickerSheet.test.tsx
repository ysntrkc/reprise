import { useRef, useState } from 'react'
import { fireEvent, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { db } from '../../db/schema'
import type { SessionExerciseDraft } from '../../features/session/types'
import { sheetChrome } from '../../test-utils/sheetChrome'
import ExercisePickerSheet from './ExercisePickerSheet'

const exercise: SessionExerciseDraft = {
  id: 'entry', exerciseId: 'squat', customName: null, orderIndex: 0, kind: 'STRENGTH', bodyweight: false,
  supersetGroup: null, targetSets: null, targetReps: null, targetWeightKg: null, targetDurationSeconds: null,
  targetRestSeconds: null, note: null, sets: [],
}
const onPick = vi.fn()
const usedSession = (id: string, performedOn: string, exerciseId: string) => ({
  id, version: 1, updatedAt: 'now', deletedAt: null, clientUpdatedAt: null,
  data: { performedOn, status: 'COMPLETED', placeId: null, routineId: null,
    exercises: [{ id: `${id}-0`, exerciseId, orderIndex: 0, kind: 'STRENGTH', bodyweight: false, sets: [] }] },
})
function Host({ swap = false, completed = false, custom = false } = {}) {
  const [open, setOpen] = useState(false)
  const trigger = useRef<HTMLButtonElement>(null)
  const current = { ...exercise, exerciseId: custom ? null : 'squat', customName: custom ? 'My squat' : null,
    sets: completed ? [{ id: 's', setIndex: 0, setType: 'WORKING' as const, reps: 8, repsLabel: null, weightKg: 60,
      perSide: false, durationSeconds: null, distanceKm: null, rpm: null, rir: null, rpe: null, restSeconds: null, completed: true, note: null }] : [] }
  return <>
    <button ref={trigger} onClick={() => setOpen(true)}>Choose exercise</button>
    {open && <ExercisePickerSheet {...(swap ? { mode: 'swap' as const, exercise: current, exerciseName: custom ? 'My squat' : 'Squat' } : { mode: 'add' as const })}
      returnFocus={trigger} onPick={onPick} onClose={() => setOpen(false)} />}
  </>
}
beforeEach(async () => {
  vi.clearAllMocks()
  await db.exercises.clear()
  await db.workoutSessions.clear()
  await db.exercises.bulkPut([
    ['squat', 'Squat', 'barbell', ['quadriceps'], ['glutes']],
    ['goblet', 'Goblet squat', 'dumbbell', ['quadriceps'], ['glutes']],
    ['press', 'Leg press', 'machine', ['quadriceps'], []],
    ['front', 'Front squat', 'barbell', ['quadriceps'], []],
    ['row', 'Cable row', 'cable', ['back'], []],
  ].map(([id, name, equipment, primaryMuscles, secondaryMuscles]) => ({
    id: String(id), version: 1, updatedAt: 'now', deletedAt: null, clientUpdatedAt: null,
    data: { name, equipment, primaryMuscles, secondaryMuscles, defaultKind: 'STRENGTH' },
  })))
})

describe('ExercisePickerSheet', () => {
  it('should_keepTheFullHeightSheetChrome_when_open', async () => {
    // Given
    render(<Host />)
    // When
    await userEvent.click(screen.getByRole('button', { name: 'Choose exercise' }))
    // Then
    expect(sheetChrome(screen.getByRole('dialog', { name: 'Add exercise' }))).toMatchInlineSnapshot(`
      {
        "after": [],
        "backdrop": "div class="fixed inset-0 z-50 bg-ground/80"",
        "body": "div class="flex-1 overflow-y-auto px-5 pt-2 pb-[max(16px,env(safe-area-inset-bottom))]"",
        "handle": "<div aria-hidden="true" class="mx-auto mt-2 h-1 w-9 shrink-0 bg-line-strong"></div>",
        "header": "header class="mb-4 flex items-center justify-between gap-2"",
        "headerChildren": [
          "h2 class="font-condensed text-3xl font-semibold"",
          "button type="button" data-variant="ghost" class="min-h-touch min-w-touch rounded-control px-4 text-base font-semibold bg-transparent text-ink-dim disabled:border-transparent disabled:bg-raise disabled:text-ink-mute "",
        ],
        "labelledBy": "h2 class="font-condensed text-3xl font-semibold"",
        "panel": "div role="dialog" aria-modal="true" class="absolute inset-x-0 bottom-0 top-16 flex flex-col border-t border-line-strong bg-raise text-ink"",
        "portalled": true,
      }
    `)
  })
  it('should_promptRatherThanRenderCatalogue_when_addingWithBlankAll', async () => {
    render(<Host />)
    await userEvent.click(screen.getByRole('button', { name: 'Choose exercise' }))
    expect(await screen.findByText('Type a name or pick equipment')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Cable row/ })).not.toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Cable' }))
    expect(await screen.findByRole('button', { name: /Cable row/ })).toBeInTheDocument()
  })
  it('should_showRecentWithUpToTenUsedExercisesNewestFirst_when_addingWithBlankAll', async () => {
    await db.workoutSessions.clear()
    await db.exercises.bulkPut(Array.from({ length: 12 }, (_, index) => ({
      id: `used-${index}`, version: 1, updatedAt: 'now', deletedAt: null, clientUpdatedAt: null,
      data: { name: `Used ${String(index).padStart(2, '0')}`, equipment: 'barbell', primaryMuscles: ['back'], secondaryMuscles: [], defaultKind: 'STRENGTH' },
    })))
    await db.workoutSessions.bulkPut(Array.from({ length: 12 }, (_, index) => usedSession(`s${index}`, `2026-10-${String(index + 1).padStart(2, '0')}`, `used-${index}`)))
    render(<Host />)
    await userEvent.click(screen.getByRole('button', { name: 'Choose exercise' }))
    const recent = await screen.findByRole('region', { name: 'Recent' })
    const rows = within(recent).getAllByRole('button')
    expect(rows).toHaveLength(10)
    expect(rows[0]).toHaveTextContent('Used 11')
    expect(rows[9]).toHaveTextContent('Used 02')
    expect(screen.getByText('Type a name or pick equipment')).toBeInTheDocument()
    await userEvent.click(within(recent).getByRole('button', { name: /Used 11/ }))
    expect(onPick).toHaveBeenCalledExactlyOnceWith({ kind: 'catalogue', exerciseId: 'used-11', name: 'Used 11', defaultKind: 'STRENGTH', equipment: 'barbell' })
  })
  it('should_showTheLastDoneDateOnEachRecentRow_when_addingWithBlankAll', async () => {
    await db.workoutSessions.bulkPut([
      usedSession('s1', '2026-10-09', 'row'),
      usedSession('s2', '2026-10-16', 'row'),
      usedSession('s3', '2026-10-14', 'goblet'),
    ])
    render(<Host />)
    await userEvent.click(screen.getByRole('button', { name: 'Choose exercise' }))
    const recent = await screen.findByRole('region', { name: 'Recent' })
    expect(within(recent).getByRole('button', { name: /Cable row.*last done 16 Oct/ })).toBeInTheDocument()
    expect(within(within(recent).getByRole('button', { name: /Cable row/ })).getByText('16 Oct')).toBeInTheDocument()
    expect(within(within(recent).getByRole('button', { name: /Goblet squat/ })).getByText('14 Oct')).toBeInTheDocument()
  })
  it('should_showDoneCountOnUsedResultsOnly_when_searching', async () => {
    await db.workoutSessions.bulkPut([
      usedSession('s1', '2026-10-01', 'goblet'),
      usedSession('s2', '2026-10-02', 'goblet'),
      usedSession('s3', '2026-10-03', 'goblet'),
    ])
    render(<Host />)
    await userEvent.click(screen.getByRole('button', { name: 'Choose exercise' }))
    fireEvent.change(screen.getByRole('searchbox'), { target: { value: 'squat' } })
    const all = await screen.findByRole('region', { name: 'All exercises' })
    expect(await within(all).findByRole('button', { name: /Goblet squat/ })).toHaveTextContent('Done 3×')
    expect(within(all).getByRole('button', { name: /Front squat/ })).not.toHaveTextContent(/Done/)
  })
  it('should_hideRecent_when_typingOrSwapping', async () => {
    await db.workoutSessions.clear()
    await db.workoutSessions.put(usedSession('s', '2026-10-01', 'row'))
    const first = render(<Host />)
    await userEvent.click(screen.getByRole('button', { name: 'Choose exercise' }))
    await screen.findByRole('region', { name: 'Recent' })
    fireEvent.change(screen.getByRole('searchbox'), { target: { value: 'row' } })
    await screen.findByRole('region', { name: 'All exercises' })
    expect(screen.queryByRole('region', { name: 'Recent' })).not.toBeInTheDocument()
    first.unmount()
    render(<Host swap />)
    await userEvent.click(screen.getByRole('button', { name: 'Choose exercise' }))
    await screen.findByRole('region', { name: 'All exercises' })
    expect(screen.queryByRole('region', { name: 'Recent' })).not.toBeInTheDocument()
  })
  it('should_rankUsedExerciseFirstInItsTier_when_searching', async () => {
    await db.workoutSessions.clear()
    await db.workoutSessions.put(usedSession('s', '2026-10-01', 'goblet'))
    render(<Host />)
    await userEvent.click(screen.getByRole('button', { name: 'Choose exercise' }))
    fireEvent.change(screen.getByRole('searchbox'), { target: { value: 'squat' } })
    const all = await screen.findByRole('region', { name: 'All exercises' })
    // exact name first; then the used word-start match ahead of the shorter unused one
    await within(all).findByRole('button', { name: /Goblet squat/ })
    const rows = within(all).getAllByRole('button')
    expect(rows[0]).toHaveTextContent(/^Squat/)
    expect(rows[1]).toHaveTextContent(/^Goblet squat/)
    expect(rows[2]).toHaveTextContent(/^Front squat/)
  })
  it.each([false, true])('should_capBlankBrowseAtFiftyAndExplainTotal_when_swapIs%s', async (swap) => {
    await db.exercises.bulkPut(Array.from({ length: 65 }, (_, index) => ({
      id: `extra-${index}`, version: 1, updatedAt: 'now', deletedAt: null, clientUpdatedAt: null,
      data: { name: `Extra ${String(index).padStart(2, '0')}`, equipment: 'barbell', primaryMuscles: ['quadriceps'], secondaryMuscles: [] },
    })))
    render(<Host swap={swap} />)
    await userEvent.click(screen.getByRole('button', { name: 'Choose exercise' }))
    if (!swap) await userEvent.click(screen.getByRole('button', { name: 'Barbell' }))
    const all = await screen.findByRole('region', { name: 'All exercises' })
    expect(await screen.findByText(`Showing 50 of ${swap ? 68 : 67}. Type to narrow.`)).toBeInTheDocument()
    expect(within(all).getAllByRole('button')).toHaveLength(swap ? 48 : 50)
    expect(screen.queryByRole('button', { name: /Extra 64/ })).not.toBeInTheDocument()
  })
  it('should_browseAndFilterBlankQueryAndEmitChoice_when_equipmentChipIsPicked', async () => {
    render(<Host />)
    await userEvent.click(screen.getByRole('button', { name: 'Choose exercise' }))
    expect(screen.getByRole('dialog', { name: 'Add exercise' })).toHaveAttribute('aria-modal', 'true')
    expect(await screen.findByText('Type a name or pick equipment')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Dumbbell' }))
    expect(await screen.findByRole('button', { name: /Goblet squat/ })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Cable row/ })).not.toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: /Goblet squat/ }))
    expect(onPick).toHaveBeenCalledExactlyOnceWith({ kind: 'catalogue', exerciseId: 'goblet', name: 'Goblet squat', defaultKind: 'STRENGTH', equipment: 'dumbbell' })
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })
  it('should_showSuggestionsOnceAboveAllAndExplainSplit_when_swappingLoggedExercise', async () => {
    render(<Host swap completed />)
    await userEvent.click(screen.getByRole('button', { name: 'Choose exercise' }))
    expect(screen.getByRole('dialog', { name: 'Swap Squat' })).toBeInTheDocument()
    expect(screen.getByText(/logged sets stay under Squat/)).toBeInTheDocument()
    const suggestions = await screen.findByRole('region', { name: 'Same muscles, other equipment' })
    expect(within(suggestions).getAllByRole('button').map((row) => row.textContent)).toEqual(['Goblet squatdumbbell · quadriceps', 'Leg pressmachine · quadriceps'])
    expect(screen.getAllByRole('button', { name: /Goblet squat/ })).toHaveLength(1)
    const all = screen.getByRole('region', { name: 'All exercises' })
    expect(within(all).queryByRole('button', { name: /Cable row/ })).not.toBeInTheDocument()
    expect(within(all).getByRole('button', { name: /Front squat/ })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /^Squat/ })).not.toBeInTheDocument()
    fireEvent.change(screen.getByRole('searchbox'), { target: { value: 'Cable' } })
    expect(await screen.findByRole('button', { name: /Cable row/ })).toBeInTheDocument()
    expect(screen.queryByRole('region', { name: 'Same muscles, other equipment' })).not.toBeInTheDocument()
  })
  it('should_skipSuggestionsAndExplainReplacement_when_customExerciseIsSwapped', async () => {
    render(<Host swap custom />)
    await userEvent.click(screen.getByRole('button', { name: 'Choose exercise' }))
    await screen.findByRole('button', { name: /Cable row/ })
    expect(screen.queryByRole('region', { name: 'Same muscles, other equipment' })).not.toBeInTheDocument()
    expect(screen.getByText(/Unlogged sets keep their reps and duration/)).toBeInTheDocument()
  })
  it('should_trimAndBoundFreeText_when_addingByName', async () => {
    render(<Host />)
    await userEvent.click(screen.getByRole('button', { name: 'Choose exercise' }))
    const search = screen.getByRole('searchbox', { name: 'Search exercises' })
    fireEvent.change(search, { target: { value: 'x'.repeat(161) } })
    expect(screen.queryByRole('button', { name: /by name/ })).not.toBeInTheDocument()
    fireEvent.change(search, { target: { value: '  My hold  ' } })
    await userEvent.click(screen.getByRole('button', { name: 'Add “My hold” by name' }))
    expect(onPick).toHaveBeenCalledExactlyOnceWith({ kind: 'custom', customName: 'My hold' })
  })
  it('should_trapAndRestoreFocusWithoutPicking_when_escapeCloses', async () => {
    render(<Host />)
    const opener = screen.getByRole('button', { name: 'Choose exercise' })
    await userEvent.click(opener)
    const search = screen.getByRole('searchbox')
    expect(search).toHaveFocus()
    await userEvent.click(screen.getByRole('button', { name: 'Barbell' }))
    await screen.findByRole('button', { name: /^Squat/ })
    const close = screen.getByRole('button', { name: 'Close' })
    close.focus()
    await userEvent.keyboard('{Shift>}{Tab}{/Shift}')
    expect(screen.getByRole('button', { name: /^Squat/ })).toHaveFocus()
    await userEvent.keyboard('{Tab}')
    expect(close).toHaveFocus()
    await userEvent.keyboard('{Escape}')
    expect(opener).toHaveFocus()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(onPick).not.toHaveBeenCalled()
  })
})
