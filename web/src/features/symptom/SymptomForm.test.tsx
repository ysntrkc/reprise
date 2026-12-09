import 'fake-indexeddb/auto'
import { fireEvent, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { components } from '../../api/types'
import { db } from '../../db/schema'
import SymptomForm from './SymptomForm'
import { saveSymptom, saveSymptomWithNewIssue } from './writes'

vi.mock('./writes', () => ({
  saveSymptom: vi.fn().mockResolvedValue('symptom-id'),
  saveSymptomWithNewIssue: vi.fn().mockResolvedValue({
    symptomId: 'symptom-id',
    issueId: 'issue-id',
  }),
}))

const issue = {
  id: '018f0000-0000-7000-8000-000000000009',
  title: 'Shoulder recovery',
  openedOn: '2026-09-23',
} satisfies components['schemas']['SymptomIssuePayload']

beforeEach(async () => {
  vi.clearAllMocks()
  await db.open()
  await db.symptomIssues.clear()
  await db.workoutSessions.clear()
  await db.exercises.clear()
  await db.symptomIssues.put({
    id: issue.id,
    version: 0,
    updatedAt: '2026-09-23T08:00:00Z',
    deletedAt: null,
    clientUpdatedAt: null,
    data: issue,
  })
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(new Date('2026-09-23T10:00:00Z'))
})

afterEach(() => {
  vi.useRealTimers()
})

describe('SymptomForm', () => {
  it('should_pairANewIssueAndSymptom_when_savedOffline', async () => {
    // Given
    const user = userEvent.setup()
    const onSaved = vi.fn()
    render(
      <SymptomForm
        today='2026-09-23'
        prefill={{ occurredOn: '2026-09-23' }}
        onSaved={onSaved}
        onCancel={vi.fn()}
      />,
    )

    // When
    await user.selectOptions(screen.getByLabelText('Body region'), 'SHOULDER_LEFT')
    await user.clear(screen.getByLabelText('Severity'))
    await user.type(screen.getByLabelText('Severity'), '4')
    await user.selectOptions(screen.getByLabelText('Issue'), 'new')
    await user.type(screen.getByLabelText('New issue title'), 'New shoulder issue')
    await user.click(screen.getByRole('button', { name: 'Save symptom' }))

    // Then
    expect(saveSymptomWithNewIssue).toHaveBeenCalledWith(
      expect.objectContaining({ bodyRegion: 'SHOULDER_LEFT', severity: 4 }),
      expect.objectContaining({ title: 'New shoulder issue', openedOn: '2026-09-23' }),
    )
    expect(saveSymptom).not.toHaveBeenCalled()
    expect(onSaved).toHaveBeenCalledWith('symptom-id')
  })

  it('should_keepAnExistingIssueId_when_itIsSelected', async () => {
    // Given
    const user = userEvent.setup()
    render(
      <SymptomForm today='2026-09-23' onSaved={vi.fn()} onCancel={vi.fn()} />,
    )

    // When
    await user.selectOptions(screen.getByLabelText('Body region'), 'SHOULDER_LEFT')
    await screen.findByRole('option', { name: issue.title })
    await user.selectOptions(screen.getByLabelText('Issue'), issue.id)
    await user.click(screen.getByRole('button', { name: 'Save symptom' }))

    // Then
    expect(saveSymptom).toHaveBeenCalledWith(
      expect.objectContaining({ issueId: issue.id }),
    )
  })

  it('should_callSaveSymptomWithNullDescription_when_descriptionIsNotTouched', async () => {
    // Given
    const user = userEvent.setup()
    render(
      <SymptomForm today='2026-09-23' onSaved={vi.fn()} onCancel={vi.fn()} />,
    )

    // When
    await user.selectOptions(screen.getByLabelText('Body region'), 'SHOULDER_LEFT')
    await user.click(screen.getByRole('button', { name: 'Save symptom' }))

    // Then
    expect(saveSymptom).toHaveBeenCalledWith(
      expect.objectContaining({ description: null }),
    )
  })

  it('should_refuseAnUnknownRegion_when_submitted', async () => {
    // Given: a row a newer release wrote, in a region this bundle does not know
    const user = userEvent.setup()
    render(
      <SymptomForm
        today='2026-09-23'
        initial={{
          id: '018f0000-0000-7000-8000-000000000003',
          version: 1,
          occurredOn: '2026-09-23',
          bodyRegion: 'NEW_REGION',
          severity: 3,
          updatedAt: '2026-09-23T09:00:00Z',
        }}
        onSaved={vi.fn()}
        onCancel={vi.fn()}
      />,
    )

    // When
    await user.click(screen.getByRole('button', { name: 'Save symptom' }))

    // Then
    expect(await screen.findByRole('alert')).toBeInTheDocument()
    expect(saveSymptom).not.toHaveBeenCalled()
    expect(saveSymptomWithNewIssue).not.toHaveBeenCalled()
  })

  it('should_refuseAFutureDate_when_submitted', async () => {
    // Given
    const user = userEvent.setup()
    render(
      <SymptomForm
        today='2026-09-23'
        prefill={{ occurredOn: '2026-09-24', bodyRegion: 'SHOULDER_LEFT' }}
        onSaved={vi.fn()}
        onCancel={vi.fn()}
      />,
    )

    // When
    await user.click(screen.getByRole('button', { name: 'Save symptom' }))

    // Then: the date input's own max refuses the day before any save is attempted
    expect(screen.getByLabelText('Date')).toBeInvalid()
    expect(saveSymptom).not.toHaveBeenCalled()
    expect(saveSymptomWithNewIssue).not.toHaveBeenCalled()
  })

  it('should_saveEditedSymptomWithIdAndVersion_when_initialProvided', async () => {
    // Given
    const user = userEvent.setup()
    const onSaved = vi.fn()
    const initial = {
      id: '018f0000-0000-7000-8000-000000000001',
      version: 2,
      occurredOn: '2026-09-23',
      bodyRegion: 'KNEE_LEFT',
      severity: 3,
      description: 'Aching knee',
      updatedAt: '2026-09-23T09:00:00Z',
    }
    render(
      <SymptomForm
        initial={initial}
        today='2026-09-23'
        onSaved={onSaved}
        onCancel={vi.fn()}
      />,
    )

    // When
    await user.clear(screen.getByLabelText('Severity'))
    await user.type(screen.getByLabelText('Severity'), '5')
    await user.click(screen.getByRole('button', { name: 'Save symptom' }))

    // Then
    expect(saveSymptom).toHaveBeenCalledWith(
      expect.objectContaining({
        id: initial.id,
        version: 2,
        severity: 5,
        bodyRegion: 'KNEE_LEFT',
      }),
    )
    expect(onSaved).toHaveBeenCalledWith('symptom-id')
  })

  it('should_callOnCancel_when_cancelButtonClicked', async () => {
    // Given
    const user = userEvent.setup()
    const onCancel = vi.fn()
    render(
      <SymptomForm
        today='2026-09-23'
        onSaved={vi.fn()}
        onCancel={onCancel}
      />,
    )

    // When
    await user.click(screen.getByRole('button', { name: 'Cancel' }))

    // Then
    expect(onCancel).toHaveBeenCalledTimes(1)
  })

  it('should_disableCustomExerciseName_when_exerciseIsChosen', async () => {
    // Given
    const user = userEvent.setup()
    const exerciseId = '018f0000-0000-7000-8000-000000000055'
    await db.exercises.put({
      id: exerciseId,
      version: 0,
      updatedAt: '2026-09-23T08:00:00Z',
      deletedAt: null,
      clientUpdatedAt: null,
      data: { name: 'Bench Press' },
    })

    render(
      <SymptomForm
        today='2026-09-23'
        onSaved={vi.fn()}
        onCancel={vi.fn()}
      />,
    )

    // When
    await screen.findByRole('option', { name: 'Bench Press' })
    await user.selectOptions(screen.getByLabelText('Exercise'), exerciseId)

    // Then
    expect(screen.getByLabelText('Exercise name')).toBeDisabled()
  })

  it('should_disableExercisePicker_when_customExerciseNameIsEntered', async () => {
    // Given
    const user = userEvent.setup()
    render(
      <SymptomForm
        today='2026-09-23'
        onSaved={vi.fn()}
        onCancel={vi.fn()}
      />,
    )

    // When
    await user.type(screen.getByLabelText('Exercise name'), 'Leg Press')

    // Then
    expect(screen.getByLabelText('Exercise')).toBeDisabled()
  })

  it('should_refuseNewIssueWithoutTitle_when_submitted', async () => {
    // Given
    const user = userEvent.setup()
    render(
      <SymptomForm
        today='2026-09-23'
        prefill={{ occurredOn: '2026-09-23', bodyRegion: 'SHOULDER_LEFT' }}
        onSaved={vi.fn()}
        onCancel={vi.fn()}
      />,
    )

    // When
    await user.selectOptions(screen.getByLabelText('Issue'), 'new')
    await user.click(screen.getByRole('button', { name: 'Save symptom' }))

    // Then: the required title field refuses the submit before any save is attempted
    expect(screen.getByLabelText('New issue title')).toBeInvalid()
    expect(saveSymptomWithNewIssue).not.toHaveBeenCalled()
    expect(saveSymptom).not.toHaveBeenCalled()
  })

  it('should_renderPreviouslyLinkedSessionAndDeletedIssue_when_notInMirror', () => {
    // Given
    const initial = {
      id: '018f0000-0000-7000-8000-000000000001',
      version: 1,
      occurredOn: '2026-09-23',
      bodyRegion: 'KNEE_LEFT',
      severity: 3,
      relatedSessionId: '018f0000-0000-7000-8000-000000000099',
      issueId: '018f0000-0000-7000-8000-000000000098',
      updatedAt: '2026-09-23T09:00:00Z',
    }

    // When
    render(
      <SymptomForm
        initial={initial}
        today='2026-09-23'
        onSaved={vi.fn()}
        onCancel={vi.fn()}
      />,
    )

    // Then
    expect(screen.getByText('Previously linked session')).toBeInTheDocument()
    expect(screen.getByText('Deleted issue')).toBeInTheDocument()
  })

  it('should_keepTheLinkedIssueSelected_when_thatIssueIsResolved', async () => {
    // Given: the entry links an issue that has since been resolved
    await db.symptomIssues.put({
      id: issue.id,
      version: 1,
      updatedAt: '2026-09-24T08:00:00Z',
      deletedAt: null,
      clientUpdatedAt: null,
      data: { ...issue, resolvedOn: '2026-09-24' },
    })
    const initial = {
      id: '018f0000-0000-7000-8000-000000000004',
      version: 1,
      occurredOn: '2026-09-23',
      bodyRegion: 'KNEE_LEFT',
      severity: 3,
      issueId: issue.id,
      updatedAt: '2026-09-23T09:00:00Z',
    } as const

    // When
    render(
      <SymptomForm initial={initial} today='2026-09-23' onSaved={vi.fn()} onCancel={vi.fn()} />,
    )

    // Then: the select still shows that issue rather than falling back to None
    expect(await screen.findByRole('option', { name: 'Shoulder recovery' })).toBeInTheDocument()
    expect(screen.getByLabelText('Issue')).toHaveValue(issue.id)
  })

  it('should_renderMirroredSessionAndExerciseOptions_when_presentInDb', async () => {
    // Given
    const sessionId = '018f0000-0000-7000-8000-000000000011'
    const exerciseId = '018f0000-0000-7000-8000-000000000022'
    await db.workoutSessions.put({
      id: sessionId,
      version: 0,
      updatedAt: '2026-09-23T08:00:00Z',
      deletedAt: null,
      clientUpdatedAt: null,
      data: { performedOn: '2026-09-23' },
    })
    await db.exercises.put({
      id: exerciseId,
      version: 0,
      updatedAt: '2026-09-23T08:00:00Z',
      deletedAt: null,
      clientUpdatedAt: null,
      data: { name: 'Squat' },
    })

    // When
    render(
      <SymptomForm
        today='2026-09-23'
        onSaved={vi.fn()}
        onCancel={vi.fn()}
      />,
    )

    // Then
    expect(await screen.findByText('Squat')).toBeInTheDocument()
    expect(await screen.findByText('2026-09-23')).toBeInTheDocument()
  })

  it('should_showErrorMessage_when_dateIsInTheFuture', async () => {
    // Given
    render(
      <SymptomForm
        today='2026-09-23'
        prefill={{ bodyRegion: 'SHOULDER_LEFT' }}
        onSaved={vi.fn()}
        onCancel={vi.fn()}
      />,
    )

    // When
    fireEvent.change(screen.getByLabelText('Date'), { target: { value: '2026-09-24' } })
    const form = screen.getByRole('button', { name: 'Save symptom' }).closest('form')!
    fireEvent.submit(form)

    // Then
    expect(await screen.findByRole('alert')).toHaveTextContent('Date must not be in the future')
    expect(saveSymptom).not.toHaveBeenCalled()
    expect(saveSymptomWithNewIssue).not.toHaveBeenCalled()
  })

  it('should_showErrorMessage_when_newIssueTitleIsBlank', async () => {
    // Given
    const user = userEvent.setup()
    render(
      <SymptomForm
        today='2026-09-23'
        prefill={{ occurredOn: '2026-09-23', bodyRegion: 'SHOULDER_LEFT' }}
        onSaved={vi.fn()}
        onCancel={vi.fn()}
      />,
    )

    // When
    await user.selectOptions(screen.getByLabelText('Issue'), 'new')
    const form = screen.getByRole('button', { name: 'Save symptom' }).closest('form')!
    fireEvent.submit(form)

    // Then
    expect(await screen.findByRole('alert')).toHaveTextContent('A title is required')
    expect(saveSymptomWithNewIssue).not.toHaveBeenCalled()
    expect(saveSymptom).not.toHaveBeenCalled()
  })

  it('should_clearError_when_subsequentSubmitSucceeds', async () => {
    // Given
    const user = userEvent.setup()
    render(
      <SymptomForm
        today='2026-09-23'
        prefill={{ bodyRegion: 'SHOULDER_LEFT' }}
        onSaved={vi.fn()}
        onCancel={vi.fn()}
      />,
    )

    // When
    fireEvent.change(screen.getByLabelText('Date'), { target: { value: '2026-09-24' } })
    const form = screen.getByRole('button', { name: 'Save symptom' }).closest('form')!
    fireEvent.submit(form)
    expect(await screen.findByRole('alert')).toBeInTheDocument()

    fireEvent.change(screen.getByLabelText('Date'), { target: { value: '2026-09-23' } })
    await user.click(screen.getByRole('button', { name: 'Save symptom' }))

    // Then
    expect(saveSymptom).toHaveBeenCalled()
    expect(screen.queryByRole('alert')).toBeNull()
  })

  it('should_notShowDeletedIssueOption_when_newIssueIsChosen', async () => {
    // Given
    const user = userEvent.setup()
    render(
      <SymptomForm
        today='2026-09-23'
        onSaved={vi.fn()}
        onCancel={vi.fn()}
      />,
    )

    // When
    await user.selectOptions(screen.getByLabelText('Issue'), 'new')

    // Then
    expect(screen.queryByRole('option', { name: 'Deleted issue' })).toBeNull()
  })
})

it('should_keepTheStepperWithinZeroAndTenAndAllowTyping_when_severityChanges', async () => {
  const user = userEvent.setup()
  render(<SymptomForm today='2026-09-23' prefill={{ bodyRegion: 'SHOULDER_LEFT' }} onSaved={vi.fn()} onCancel={vi.fn()} />)
  const input = screen.getByRole('spinbutton', { name: 'Severity' })
  const lower = screen.getByRole('button', { name: 'Lower severity' })
  const raise = screen.getByRole('button', { name: 'Raise severity' })
  expect(lower).toHaveAttribute('aria-disabled', 'true')
  for (let n = 0; n < 11; n++) await user.click(raise)
  expect(input).toHaveValue(10)
  expect(raise).toHaveAttribute('aria-disabled', 'true')
  for (let n = 0; n < 11; n++) await user.click(lower)
  expect(input).toHaveValue(0)
  expect(lower).toHaveAttribute('aria-disabled', 'true')
  fireEvent.change(input, { target: { value: '7' } })
  await user.click(lower)
  expect(input).toHaveValue(6)
  await user.click(screen.getByRole('button', { name: 'Save symptom' }))
  expect(saveSymptom).toHaveBeenCalledWith(expect.objectContaining({ severity: 6 }))
  expect(lower).toHaveClass('min-h-14')
  expect(raise).toHaveClass('min-h-14')
})

it('should_useTheFixed56pxFooter_when_theFullScreenEditorIsRendered', () => {
  render(<SymptomForm fullScreen onSaved={vi.fn()} onCancel={vi.fn()} />)
  const save = screen.getByRole('button', { name: 'Save symptom' })
  expect(save).toHaveClass('min-h-14')
  expect(save.closest('footer')).toHaveClass('fixed', 'bottom-0')
})


it('should_keepStepperFocusAtBothBounds_when_theLastStepIsTaken', async () => {
  render(<SymptomForm prefill={{ severity: 1 }} onSaved={vi.fn()} onCancel={vi.fn()} />)
  const user = userEvent.setup()
  const lower = screen.getByRole('button', { name: 'Lower severity' })
  const raise = screen.getByRole('button', { name: 'Raise severity' })
  await user.click(lower)
  expect(document.activeElement).toBe(lower)
  expect(lower).toBeEnabled()
  expect(lower).toHaveAttribute('aria-disabled', 'true')
  await user.click(lower)
  expect(screen.getByRole('spinbutton', { name: 'Severity' })).toHaveValue(0)
  fireEvent.change(screen.getByRole('spinbutton', { name: 'Severity' }), { target: { value: '9' } })
  await user.click(raise)
  expect(document.activeElement).toBe(raise)
  expect(raise).toBeEnabled()
  expect(raise).toHaveAttribute('aria-disabled', 'true')
  await user.click(raise)
  expect(screen.getByRole('spinbutton', { name: 'Severity' })).toHaveValue(10)
})
