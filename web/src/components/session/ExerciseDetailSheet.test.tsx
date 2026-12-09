import { useRef, useState } from 'react'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { db } from '../../db/schema'
import { parseSessionDraft } from '../../features/session/validate'
import type { SessionExerciseDraft } from '../../features/session/types'
import { sheetChrome } from '../../test-utils/sheetChrome'
import ExerciseDetailSheet from './ExerciseDetailSheet'

const exercise: SessionExerciseDraft = {
  id: 'entry', exerciseId: 'squat', customName: null, orderIndex: 0, kind: 'STRENGTH',
  bodyweight: false, supersetGroup: null, targetSets: null, targetReps: null,
  targetWeightKg: null, targetDurationSeconds: null, targetRestSeconds: null, note: null, sets: [],
}
const onChange = vi.fn()
const onRecordSymptom = vi.fn()
function Host({ value = exercise, readOnly = false }: { value?: SessionExerciseDraft; readOnly?: boolean }) {
  const [open, setOpen] = useState(false)
  const trigger = useRef<HTMLButtonElement>(null)
  return <MemoryRouter>
    <button ref={trigger} onClick={() => setOpen(true)}>About exercise</button>
    {open && <ExerciseDetailSheet exercise={value} exerciseName={value.customName ?? 'Squat'} readOnly={readOnly}
      returnFocus={trigger} onExerciseChange={onChange} onRecordSymptom={onRecordSymptom} onClose={() => setOpen(false)} />}
  </MemoryRouter>
}
beforeEach(async () => {
  vi.clearAllMocks()
  await db.exercises.clear()
  await db.exercises.put({ id: 'squat', version: 1, updatedAt: 'now', deletedAt: null, clientUpdatedAt: null,
    data: { name: 'Squat', equipment: 'barbell', level: 'beginner', primaryMuscles: ['quadriceps'], secondaryMuscles: ['glutes'],
      instructions: ['Stand tall.', 'Bend your knees.'], imagePaths: ['Squat/0.jpg'], source: 'FREE_EXERCISE_DB' } })
})

describe('ExerciseDetailSheet', () => {
  it('should_keepTheFullHeightStackedSheetChrome_when_open', async () => {
    // Given
    render(<Host />)
    // When
    await userEvent.click(screen.getByRole('button', { name: 'About exercise' }))
    // Then
    expect(sheetChrome(screen.getByRole('dialog', { name: 'Squat' }))).toMatchInlineSnapshot(`
      {
        "after": [],
        "backdrop": "div class="fixed inset-0 z-50 bg-ground/80"",
        "body": "div class="flex flex-1 flex-col gap-4 overflow-y-auto px-5 pt-2 pb-[max(16px,env(safe-area-inset-bottom))]"",
        "handle": "<div aria-hidden="true" class="mx-auto mt-2 h-1 w-9 shrink-0 bg-line-strong"></div>",
        "header": "header class="flex items-center justify-between gap-2"",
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
  it('should_readFactsImagesAndInstructionsOffline_when_catalogueExerciseOpens', async () => {
    render(<Host />)
    await userEvent.click(screen.getByRole('button', { name: 'About exercise' }))
    expect(screen.getByRole('dialog', { name: 'Squat' })).toHaveAttribute('aria-modal', 'true')
    expect(await screen.findByText('barbell')).toBeInTheDocument()
    expect(screen.getByText('beginner')).toBeInTheDocument()
    expect(screen.getByText('Works quadriceps · also glutes')).toBeInTheDocument()
    expect(screen.getByRole('img', { name: 'Squat, position 1' })).toBeInTheDocument()
    expect(within(screen.getByRole('list')).getAllByRole('listitem').map((row) => row.textContent)).toEqual(['Stand tall.', 'Bend your knees.'])
    expect(screen.getByRole('link', { name: 'Open in library' })).toHaveAttribute('href', '/exercises/squat')
    await userEvent.click(screen.getByRole('button', { name: 'Hold' }))
    expect(onChange).toHaveBeenCalledExactlyOnceWith('entry', { kind: 'HOLD', targetSetReps: null })
    await userEvent.click(screen.getByRole('button', { name: 'Record a symptom for Squat' }))
    expect(onRecordSymptom).toHaveBeenCalledExactlyOnceWith(exercise)
  })
  it.each(['Hold', 'Cardio'])('should_saveTheDraft_when_aFrozenRepPlanChangesTo%s', async (kind) => {
    // Given
    const planned = { ...exercise, id: '018f0000-0000-7000-8000-00000000e8e5',
      exerciseId: null, customName: 'Squat', targetSets: 2, targetSetReps: ['8', '6'] }
    render(<Host value={planned} />)
    await userEvent.click(screen.getByRole('button', { name: 'About exercise' }))

    // When
    await userEvent.click(screen.getByRole('button', { name: kind }))
    const patch = onChange.mock.calls[0]![1] as Partial<SessionExerciseDraft>

    // Then: the same validator used by the save path accepts the edited draft.
    const saved = parseSessionDraft({ performedOn: '2026-10-24', placeId: null, status: 'DRAFT',
      startedAt: null, completedAt: null, durationSeconds: null, perceivedEffort: null,
      note: null, routineId: null, exercises: [{ ...planned, ...patch }] })
    expect(saved.exercises[0]!.kind).toBe(kind.toUpperCase())
    expect(saved.exercises[0]!.targetSetReps).toBeNull()
  })

  it('should_writeTheExerciseNote_when_theUserEditsIt', async () => {
    // Given
    render(<Host value={{ ...exercise, note: 'Brace' }} />)
    await userEvent.click(screen.getByRole('button', { name: 'About exercise' }))
    const field = screen.getByRole('textbox', { name: 'Note for this exercise' })
    expect(field).toHaveValue('Brace')

    // When
    await userEvent.type(field, ', knees out')

    // Then
    expect(field).toHaveValue('Brace, knees out')
    expect(onChange).toHaveBeenLastCalledWith('entry', { note: 'Brace, knees out' })
  })

  it('should_storeNull_when_theNoteIsCleared', async () => {
    render(<Host value={{ ...exercise, note: 'Brace' }} />)
    await userEvent.click(screen.getByRole('button', { name: 'About exercise' }))

    await userEvent.clear(screen.getByRole('textbox', { name: 'Note for this exercise' }))

    expect(onChange).toHaveBeenLastCalledWith('entry', { note: null })
  })

  it('should_disableTheNote_when_sessionIsCompleted', async () => {
    render(<Host readOnly value={{ ...exercise, note: 'Brace' }} />)
    await userEvent.click(screen.getByRole('button', { name: 'About exercise' }))

    expect(screen.getByRole('textbox', { name: 'Note for this exercise' })).toBeDisabled()
  })
  it('should_showOnlyNameAndControls_when_customNameHasNoCatalogueRow', async () => {
    render(<Host value={{ ...exercise, exerciseId: null, customName: 'My hold' }} />)
    await userEvent.click(screen.getByRole('button', { name: 'About exercise' }))
    expect(screen.getByRole('dialog', { name: 'My hold' })).toBeInTheDocument()
    expect(screen.queryByRole('link')).not.toBeInTheDocument()
    expect(screen.queryByRole('list')).not.toBeInTheDocument()
    expect(screen.queryByText(/Works/)).not.toBeInTheDocument()
    expect(screen.getByRole('group', { name: 'Logged as' })).toBeInTheDocument()
  })
  it('should_disableKindButAllowSymptom_when_sessionIsCompleted', async () => {
    render(<Host readOnly />)
    await userEvent.click(screen.getByRole('button', { name: 'About exercise' }))
    for (const label of ['Strength', 'Cardio', 'Hold']) expect(screen.getByRole('button', { name: label })).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Strength' })).toHaveAttribute('aria-pressed', 'true')
    expect(screen.getByRole('button', { name: 'Record a symptom for Squat' })).toBeEnabled()
  })
  it('should_trapFocusIncludingLibraryAndRestoreIt_when_escapeCloses', async () => {
    render(<Host />)
    const opener = screen.getByRole('button', { name: 'About exercise' })
    await userEvent.click(opener)
    const close = screen.getByRole('button', { name: 'Close' })
    expect(close).toHaveFocus()
    const link = await screen.findByRole('link', { name: 'Open in library' })
    await userEvent.keyboard('{Shift>}{Tab}{/Shift}')
    expect(link).toHaveFocus()
    await userEvent.keyboard('{Tab}')
    expect(close).toHaveFocus()
    await userEvent.keyboard('{Escape}')
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(opener).toHaveFocus()
    expect(document.body.style.overflow).toBe('')
    expect(onChange).not.toHaveBeenCalled()
  })

  it('should_restoreFocusInsideTheSheet_when_EscapeClosesThePictureViewer', async () => {
    // Given
    render(<Host />)
    const sheetOpener = screen.getByRole('button', { name: 'About exercise' })
    await userEvent.click(sheetOpener)
    const sheet = screen.getByRole('dialog', { name: 'Squat' })
    const picture = await within(sheet).findByRole('button', { name: 'Squat, position 1. Open full screen' })
    await userEvent.click(picture)
    const viewer = screen.getByRole('dialog', { name: 'Squat pictures' })
    expect(within(viewer).getByRole('status')).toHaveTextContent('1 / 1 · From free-exercise-db')

    // When
    await userEvent.keyboard('{Escape}')

    // Then
    await waitFor(() => expect(viewer).not.toBeInTheDocument())
    expect(sheet).toBeInTheDocument()
    expect(picture).toHaveFocus()
    expect(document.body.style.overflow).toBe('hidden')
    await userEvent.keyboard('{Escape}')
    expect(sheet).not.toBeInTheDocument()
    expect(sheetOpener).toHaveFocus()
    expect(document.body.style.overflow).toBe('')
  })

  it('should_restoreBodyScrollingAndConsumeTheMarker_when_theSheetUnmountsWithTheViewerOpen', async () => {
    // Given
    const historyState = { idx: 1, key: 'session' }
    window.history.replaceState(historyState, '', '/sessions/entry')
    const { unmount } = render(<Host />)
    await userEvent.click(screen.getByRole('button', { name: 'About exercise' }))
    await userEvent.click(await screen.findByRole('button', { name: 'Squat, position 1. Open full screen' }))
    expect(screen.getByRole('dialog', { name: 'Squat pictures' })).toBeInTheDocument()
    expect(document.body.style.overflow).toBe('hidden')

    // When
    unmount()

    // Then
    expect(document.body.style.overflow).toBe('')
    await waitFor(() => expect(window.history.state).toEqual(historyState))
  })

  it('should_creditFreeExerciseDb_when_itsExerciseOpensInTheSheet', async () => {
    // Given / When
    render(<Host />)
    await userEvent.click(screen.getByRole('button', { name: 'About exercise' }))

    // Then
    const sheet = screen.getByRole('dialog', { name: 'Squat' })
    expect(await within(sheet).findByRole('link', { name: 'free-exercise-db' })).toHaveAttribute('href', 'https://github.com/yuhonas/free-exercise-db')
  })
})
