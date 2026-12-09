import 'fake-indexeddb/auto'
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { components } from '../api/types'
import { db } from '../db/schema'
import { regionLabel } from '../features/symptom/regions'
import { formatIsoDay } from '../features/stats/dates'
import {
  deleteIssue,
  setIssueResolved,
} from '../features/symptom/writes'
import SymptomDiaryPage from './SymptomDiaryPage'

vi.mock('../features/symptom/writes', () => ({
  deleteIssue: vi.fn().mockResolvedValue(undefined),
  setIssueResolved: vi.fn().mockResolvedValue(undefined),
  deleteSymptom: vi.fn().mockResolvedValue(undefined),
  removeSymptomLink: vi.fn().mockResolvedValue(undefined),
}))

const older = {
  id: '018f0000-0000-7000-8000-000000000001',
  occurredOn: '2026-09-22',
  bodyRegion: 'SHOULDER_LEFT',
  severity: 2,
  description: 'Older entry',
} satisfies components['schemas']['SymptomEntryPayload']

const newer = {
  id: '018f0000-0000-7000-8000-000000000002',
  occurredOn: '2026-09-23',
  bodyRegion: 'NEW_REGION',
  severity: 4,
  description: 'Newer entry',
  issueId: '018f0000-0000-7000-8000-000000000009',
} satisfies components['schemas']['SymptomEntryPayload']

async function seed(payload: components['schemas']['SymptomEntryPayload']) {
  await db.symptomEntries.put({
    id: payload.id,
    version: 0,
    updatedAt: '2026-09-23T08:00:00Z',
    deletedAt: null,
    clientUpdatedAt: null,
    data: payload,
  })
}

async function seedIssue(payload: components['schemas']['SymptomIssuePayload']) {
  await db.symptomIssues.put({
    id: payload.id,
    version: 0,
    updatedAt: '2026-09-23T08:00:00Z',
    deletedAt: null,
    clientUpdatedAt: null,
    data: payload,
  })
}

async function chooseFilter(user: ReturnType<typeof userEvent.setup>, kind: 'region' | 'issue', value: string) {
  await user.click(screen.getByRole('button', { name: `Filter by ${kind}` }))
  const sheet = screen.getByRole('dialog', { name: `Filter by ${kind}` })
  const label = kind === 'region' ? value === '' ? 'All regions' : regionLabel(value) : value
  await user.click(await within(sheet).findByRole('button', { name: label }))
}

beforeEach(async () => {
  vi.clearAllMocks()
  await db.open()
  await db.symptomEntries.clear()
  await db.symptomIssues.clear()
  await db.outbox.clear()
  await seed(older)
  await seed(newer)
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(new Date('2026-09-23T10:00:00Z'))
})

afterEach(() => {
  vi.useRealTimers()
})

describe('SymptomDiaryPage', () => {
  it('should_groupNewestFirstAndShowRawUnknownRegion_when_rowsArePulled', async () => {
    // Given/When
    render(
      <MemoryRouter>
        <SymptomDiaryPage />
      </MemoryRouter>,
    )

    // Then
    const newerDate = formatIsoDay(newer.occurredOn)
    const olderDate = formatIsoDay(older.occurredOn)
    await screen.findByRole('heading', { name: olderDate })
    const days = screen.getAllByRole('heading', { level: 2 })
    expect(days.map((heading) => heading.textContent)).toContain(newerDate)
    expect(days.map((heading) => heading.textContent)).toContain(olderDate)
    expect(days.indexOf(screen.getByRole('heading', { name: newerDate }))).toBeLessThan(
      days.indexOf(screen.getByRole('heading', { name: olderDate })),
    )
    expect(screen.getByText('NEW_REGION')).toBeInTheDocument()
    expect(screen.getByText('Deleted issue')).toBeInTheDocument()
  })

  it('should_filterByRegion_when_aRegionIsChosen', async () => {
    // Given
    const user = userEvent.setup()
    render(
      <MemoryRouter>
        <SymptomDiaryPage />
      </MemoryRouter>,
    )
    await screen.findByText('Older entry')

    // When
    await chooseFilter(user, 'region', 'SHOULDER_LEFT')

    // Then: the list keeps the earlier rows until the live query answers for the new filter
    await waitFor(() => expect(screen.queryByText('Newer entry')).not.toBeInTheDocument())
    expect(screen.getByText('Older entry')).toBeInTheDocument()
  })

  it('should_offerPerLinkRepair_when_aMutationWaitsForItsIssue', async () => {
    // Given
    await db.outbox.put({
      entityType: 'SYMPTOM_ENTRY',
      entityId: newer.id,
      operation: 'UPSERT',
      baseVersion: null,
      clientUpdatedAt: '2026-09-23T08:00:00Z',
      queuedAt: '2026-09-23T08:00:00Z',
      payload: newer,
      waitingOn: 'UNRESOLVED_REFERENCE',
      waitingSince: '2026-09-23T08:00:00Z',
    })
    render(
      <MemoryRouter>
        <SymptomDiaryPage />
      </MemoryRouter>,
    )
    const item = (await screen.findByText('Newer entry')).closest('article')!

    // When/Then
    expect(within(item).getByText('Waiting for linked record')).toBeInTheDocument()
    expect(
      await within(item).findByRole('button', { name: 'Remove issue link' }),
    ).toBeInTheDocument()
    expect(within(item).getByRole('link', { name: 'Choose another issue' })).toBeInTheDocument()
  })

  it('should_renderAllEntriesUnderSameDateHeading_when_twoEntriesShareDate', async () => {
    // Given
    const secondSameDay = {
      id: '018f0000-0000-7000-8000-000000000003',
      occurredOn: '2026-09-23',
      bodyRegion: 'KNEE_LEFT',
      severity: 3,
      description: 'Second same-day entry',
    } satisfies components['schemas']['SymptomEntryPayload']
    await seed(secondSameDay)

    // When
    render(
      <MemoryRouter>
        <SymptomDiaryPage />
      </MemoryRouter>,
    )

    // Then
    await screen.findByText('Newer entry')
    expect(screen.getByText('Second same-day entry')).toBeInTheDocument()
    const sameDayHeading = screen.getByRole('heading', {
      level: 2,
      name: formatIsoDay('2026-09-23'),
    })
    const dateSection = sameDayHeading.closest('section')!
    expect(within(dateSection).getByText('Newer entry')).toBeInTheDocument()
    expect(within(dateSection).getByText('Second same-day entry')).toBeInTheDocument()
  })

  it('should_renderResolvedIssueUnderResolvedIssuesSection_when_issueIsResolved', async () => {
    // Given
    const resolvedIssue = {
      id: '018f0000-0000-7000-8000-000000000010',
      title: 'Resolved rotator strain',
      openedOn: '2026-09-01',
      resolvedOn: '2026-09-20',
      bodyRegion: 'SHOULDER_RIGHT',
    } satisfies components['schemas']['SymptomIssuePayload']
    await seedIssue(resolvedIssue)

    // When
    render(
      <MemoryRouter>
        <SymptomDiaryPage />
      </MemoryRouter>,
    )

    // Then
    await screen.findByText('Resolved issues')
    const openSection = screen.getByRole('region', { name: 'Open issues' })
    expect(within(openSection).queryByText('Resolved rotator strain')).not.toBeInTheDocument()
    const resolvedSummary = screen.getByText('Resolved issues')
    const resolvedDetails = resolvedSummary.closest('details')!
    expect(within(resolvedDetails).getByText('Resolved rotator strain')).toBeInTheDocument()
  })

  it('should_callSetIssueResolvedWithToday_when_closingOpenIssue', async () => {
    // Given
    const user = userEvent.setup()
    const openIssue = {
      id: '018f0000-0000-7000-8000-000000000020',
      title: 'Active shoulder impingement',
      openedOn: '2026-09-21',
      bodyRegion: 'SHOULDER_LEFT',
    } satisfies components['schemas']['SymptomIssuePayload']
    await seedIssue(openIssue)
    render(
      <MemoryRouter>
        <SymptomDiaryPage />
      </MemoryRouter>,
    )
    const openSection = screen.getByRole('region', { name: 'Open issues' })
    const closeButton = await within(openSection).findByRole('button', { name: 'Close issue' })

    // When
    await user.click(closeButton)

    // Then
    expect(setIssueResolved).toHaveBeenCalledWith(openIssue.id, '2026-09-23')
  })

  it('should_callSetIssueResolvedWithNull_when_reopeningResolvedIssue', async () => {
    // Given
    const user = userEvent.setup()
    const resolvedIssue = {
      id: '018f0000-0000-7000-8000-000000000021',
      title: 'Healed hamstring strain',
      openedOn: '2026-09-01',
      resolvedOn: '2026-09-20',
    } satisfies components['schemas']['SymptomIssuePayload']
    await seedIssue(resolvedIssue)
    render(
      <MemoryRouter>
        <SymptomDiaryPage />
      </MemoryRouter>,
    )
    await user.click(await screen.findByText('Resolved issues'))
    const reopenButton = await screen.findByRole('button', { name: 'Reopen issue' })

    // When
    await user.click(reopenButton)

    // Then
    expect(setIssueResolved).toHaveBeenCalledWith(resolvedIssue.id, null)
  })

  it('should_callDeleteIssue_when_deleteButtonClicked', async () => {
    // Given
    const user = userEvent.setup()
    const openIssue = {
      id: '018f0000-0000-7000-8000-000000000030',
      title: 'Temporary issue to delete',
      openedOn: '2026-09-22',
    } satisfies components['schemas']['SymptomIssuePayload']
    await seedIssue(openIssue)
    render(
      <MemoryRouter>
        <SymptomDiaryPage />
      </MemoryRouter>,
    )
    const openSection = screen.getByRole('region', { name: 'Open issues' })
    await user.click(await within(openSection).findByRole('button', { name: /^More for / }))
    const deleteButton = screen.getByRole('button', { name: 'Delete issue' })

    // When
    await user.click(deleteButton)
    const confirmButton = await screen.findByRole('button', {
      name: 'Confirm delete',
    })
    await user.click(confirmButton)

    // Then
    expect(deleteIssue).toHaveBeenCalledWith(openIssue.id)
  })

  it('should_notCallDelete_when_firstTapOnlyOnIssue', async () => {
    // Given
    const user = userEvent.setup()
    const openIssue = {
      id: '018f0000-0000-7000-8000-000000000031',
      title: 'Issue to keep untouched',
      openedOn: '2026-09-22',
    } satisfies components['schemas']['SymptomIssuePayload']
    await seedIssue(openIssue)
    render(
      <MemoryRouter>
        <SymptomDiaryPage />
      </MemoryRouter>,
    )
    const openSection = screen.getByRole('region', { name: 'Open issues' })
    await user.click(await within(openSection).findByRole('button', { name: /^More for / }))
    const deleteButton = screen.getByRole('button', { name: 'Delete issue' })

    // When
    await user.click(deleteButton)

    // Then
    expect(deleteIssue).not.toHaveBeenCalled()
    expect(screen.getByText('Delete this issue?')).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: 'Confirm delete' }),
    ).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Keep' })).toBeInTheDocument()
  })

  it('should_cancelWithoutCallingDelete_when_keepClickedOnIssue', async () => {
    // Given
    const user = userEvent.setup()
    const openIssue = {
      id: '018f0000-0000-7000-8000-000000000032',
      title: 'Issue to cancel delete',
      openedOn: '2026-09-22',
    } satisfies components['schemas']['SymptomIssuePayload']
    await seedIssue(openIssue)
    render(
      <MemoryRouter>
        <SymptomDiaryPage />
      </MemoryRouter>,
    )
    const openSection = screen.getByRole('region', { name: 'Open issues' })
    await user.click(await within(openSection).findByRole('button', { name: /^More for / }))
    const deleteButton = screen.getByRole('button', { name: 'Delete issue' })
    await user.click(deleteButton)

    // When
    await user.click(screen.getByRole('button', { name: 'Keep' }))

    // Then
    expect(deleteIssue).not.toHaveBeenCalled()
    expect(screen.queryByText('Delete this issue?')).not.toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: 'Delete issue' }),
    ).toBeInTheDocument()
  })

  it('should_applyConfirmOnlyToTappedRow_when_severalIssueRowsExist', async () => {
    // Given
    const user = userEvent.setup()
    const firstIssue = {
      id: '018f0000-0000-7000-8000-000000000041',
      title: 'First issue',
      openedOn: '2026-09-22',
    } satisfies components['schemas']['SymptomIssuePayload']
    const secondIssue = {
      id: '018f0000-0000-7000-8000-000000000042',
      title: 'Second issue',
      openedOn: '2026-09-22',
    } satisfies components['schemas']['SymptomIssuePayload']
    await seedIssue(firstIssue)
    await seedIssue(secondIssue)
    render(
      <MemoryRouter>
        <SymptomDiaryPage />
      </MemoryRouter>,
    )
    const openSection = screen.getByRole('region', { name: 'Open issues' })
    const firstRow = (await within(openSection).findByText('First issue')).closest('li')!
    const secondRow = (await within(openSection).findByText('Second issue')).closest('li')!

    // When
    await user.click(within(firstRow).getByRole('button', { name: 'More for First issue' }))
    await user.click(screen.getByRole('button', { name: 'Delete issue' }))

    // Then
    expect(screen.getByText('Delete this issue?')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Confirm delete' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Keep' })).toBeInTheDocument()
    expect(within(secondRow).queryByText('Delete this issue?')).not.toBeInTheDocument()
    expect(screen.getByRole('dialog', { name: firstIssue.title })).toBeInTheDocument()
    expect(within(secondRow).getByRole('button', { name: 'More for Second issue' })).toBeInTheDocument()
    expect(within(secondRow).queryByRole('button', { name: 'Delete issue' })).not.toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Confirm delete' }))
    expect(deleteIssue).toHaveBeenCalledWith(firstIssue.id)
    expect(deleteIssue).not.toHaveBeenCalledWith(secondIssue.id)
  })

  it('should_disableConfirmButton_when_issueDeleteIsInFlight', async () => {
    // Given
    const user = userEvent.setup()
    let resolveDelete!: () => void
    const pending = new Promise<void>((resolve) => {
      resolveDelete = resolve
    })
    vi.mocked(deleteIssue).mockReturnValueOnce(pending)
    const openIssue = {
      id: '018f0000-0000-7000-8000-000000000050',
      title: 'In-flight issue',
      openedOn: '2026-09-22',
    } satisfies components['schemas']['SymptomIssuePayload']
    await seedIssue(openIssue)
    render(
      <MemoryRouter>
        <SymptomDiaryPage />
      </MemoryRouter>,
    )
    const openSection = screen.getByRole('region', { name: 'Open issues' })
    await user.click(await within(openSection).findByRole('button', { name: /^More for / }))
    const deleteButton = screen.getByRole('button', { name: 'Delete issue' })
    await user.click(deleteButton)

    // When
    const confirmButton = screen.getByRole('button', { name: 'Confirm delete' })
    await user.click(confirmButton)

    // Then
    expect(confirmButton).toBeDisabled()
    resolveDelete()
  })

  it('should_filterByIssue_when_anIssueIsChosen', async () => {
    // Given
    const user = userEvent.setup()
    const targetIssue = {
      id: '018f0000-0000-7000-8000-000000000009',
      title: 'Linked target issue',
      openedOn: '2026-09-20',
    } satisfies components['schemas']['SymptomIssuePayload']
    await seedIssue(targetIssue)
    render(
      <MemoryRouter>
        <SymptomDiaryPage />
      </MemoryRouter>,
    )
    await screen.findByText('Newer entry')
    expect(screen.getByText('Older entry')).toBeInTheDocument()

    // When
    await chooseFilter(user, 'issue', targetIssue.title)

    // Then: the list keeps the earlier rows until the live query answers for the new filter
    await waitFor(() => expect(screen.queryByText('Older entry')).not.toBeInTheDocument())
    expect(screen.getByText('Newer entry')).toBeInTheDocument()
  })

  it('should_showEmptyMessage_when_noSymptomsAreRecorded', async () => {
    // Given
    await db.symptomEntries.clear()

    // When
    render(
      <MemoryRouter>
        <SymptomDiaryPage />
      </MemoryRouter>,
    )

    // Then
    expect(await screen.findByText('No symptoms recorded yet.')).toBeInTheDocument()
    const olderDate = formatIsoDay(older.occurredOn)
    expect(screen.queryByRole('heading', { level: 2, name: olderDate })).not.toBeInTheDocument()
  })

  it('should_filterTheChartAndListTogether_when_rangeChanges', async () => {
    // Given
    const user = userEvent.setup()
    vi.setSystemTime(new Date('2026-09-27T10:00:00Z'))
    await db.symptomEntries.clear()
    const oldEntry = {
      id: '018f0000-0000-7000-8000-000000000081',
      occurredOn: '2026-06-01',
      bodyRegion: 'SHOULDER_LEFT',
      severity: 2,
      description: 'Older entry',
    } satisfies components['schemas']['SymptomEntryPayload']
    const recentEntry = {
      id: '018f0000-0000-7000-8000-000000000082',
      occurredOn: '2026-09-27',
      bodyRegion: 'SHOULDER_LEFT',
      severity: 5,
      description: 'Recent entry',
    } satisfies components['schemas']['SymptomEntryPayload']
    await seed(oldEntry)
    await seed(recentEntry)

    const { container } = render(
      <MemoryRouter>
        <SymptomDiaryPage />
      </MemoryRouter>,
    )
    await screen.findByText('Older entry')
    expect(screen.getByText('Recent entry')).toBeInTheDocument()

    // When
    await chooseFilter(user, 'region', 'SHOULDER_LEFT')

    // Then
    expect(screen.getByRole('img', { name: /severity/i })).toBeInTheDocument()
    expect(screen.getByText('Older entry')).toBeInTheDocument()
    expect(screen.getByText('Recent entry')).toBeInTheDocument()
    expect(container.querySelectorAll('circle')).toHaveLength(2)

    // When
    await user.click(screen.getByRole('button', { name: '3M' }))

    // Then
    expect(screen.getByRole('img', { name: /severity/i })).toBeInTheDocument()
    expect(screen.queryByText('Older entry')).not.toBeInTheDocument()
    expect(screen.getByText('Recent entry')).toBeInTheDocument()
    expect(container.querySelectorAll('circle')).toHaveLength(1)

    // When
    await user.click(screen.getByRole('button', { name: 'All' }))

    // Then
    expect(screen.getByRole('img', { name: /severity/i })).toBeInTheDocument()
    expect(screen.getByText('Older entry')).toBeInTheDocument()
    expect(screen.getByText('Recent entry')).toBeInTheDocument()
    expect(container.querySelectorAll('circle')).toHaveLength(2)
  })

  it('should_showNoChart_when_regionIsNotSelected', async () => {
    // Given
    const user = userEvent.setup()
    const targetIssue = {
      id: '018f0000-0000-7000-8000-000000000099',
      title: 'Knee strain',
      openedOn: '2026-09-20',
    } satisfies components['schemas']['SymptomIssuePayload']
    await seedIssue(targetIssue)

    // When
    render(
      <MemoryRouter>
        <SymptomDiaryPage />
      </MemoryRouter>,
    )
    await screen.findByText('Older entry')

    // Then
    expect(screen.queryByRole('img', { name: /severity/i })).not.toBeInTheDocument()

    // When
    await chooseFilter(user, 'issue', targetIssue.title)

    // Then
    expect(screen.queryByRole('img', { name: /severity/i })).not.toBeInTheDocument()
  })

  it('should_showChartEmptyMessage_when_selectedRegionHasNoEntries', async () => {
    // Given
    const user = userEvent.setup()
    render(
      <MemoryRouter>
        <SymptomDiaryPage />
      </MemoryRouter>,
    )
    await screen.findByText('Older entry')

    // When
    await chooseFilter(user, 'region', 'CALF_RIGHT')

    // Then
    expect(
      await screen.findByText('No symptoms for this region in this range.'),
    ).toBeInTheDocument()
    expect(screen.queryByRole('img', { name: /severity/i })).not.toBeInTheDocument()
  })

  it('should_filterChartAndListByEndBound_when_customRangeIsApplied', async () => {
    // Given
    const user = userEvent.setup()
    const newerSameRegion = {
      id: '018f0000-0000-7000-8000-000000000003',
      occurredOn: '2026-09-23',
      bodyRegion: 'SHOULDER_LEFT',
      severity: 3,
      description: 'Newer shoulder entry',
    } satisfies components['schemas']['SymptomEntryPayload']
    await seed(newerSameRegion)
    const { container } = render(
      <MemoryRouter>
        <SymptomDiaryPage />
      </MemoryRouter>,
    )
    await screen.findByText('Older entry')
    expect(screen.getByText('Newer shoulder entry')).toBeInTheDocument()

    // When
    await chooseFilter(user, 'region', 'SHOULDER_LEFT')
    await user.click(screen.getByRole('button', { name: 'Custom' }))
    fireEvent.change(screen.getByLabelText('From'), { target: { value: '2026-09-01' } })
    fireEvent.change(screen.getByLabelText('To'), { target: { value: '2026-09-22' } })
    await user.click(screen.getByRole('button', { name: 'Apply' }))

    // Then
    expect(screen.getByText('Older entry')).toBeInTheDocument()
    expect(screen.queryByText('Newer shoulder entry')).not.toBeInTheDocument()
    expect(screen.queryByText('Newer entry')).not.toBeInTheDocument()
    expect(container.querySelectorAll('circle')).toHaveLength(1)
  })

  it('should_resetRange_when_regionIsCleared', async () => {
    // Given
    const user = userEvent.setup()
    render(
      <MemoryRouter>
        <SymptomDiaryPage />
      </MemoryRouter>,
    )
    await screen.findByText('Older entry')
    expect(screen.getByText('Newer entry')).toBeInTheDocument()

    // When
    await chooseFilter(user, 'region', 'SHOULDER_LEFT')
    await user.click(screen.getByRole('button', { name: 'Custom' }))
    fireEvent.change(screen.getByLabelText('From'), { target: { value: '2026-09-23' } })
    fireEvent.change(screen.getByLabelText('To'), { target: { value: '2026-09-23' } })
    await user.click(screen.getByRole('button', { name: 'Apply' }))

    // Then
    expect(screen.queryByText('Older entry')).not.toBeInTheDocument()

    // When
    await chooseFilter(user, 'region', '')

    // Then
    expect(await screen.findByText('Older entry')).toBeInTheDocument()
    expect(await screen.findByText('Newer entry')).toBeInTheDocument()
  })
})

it('should_openTheRegionPickerAndReturnFocus_when_aFilterIsSelected', async () => {
  const user = userEvent.setup()
  render(<MemoryRouter><SymptomDiaryPage /></MemoryRouter>)
  await screen.findByText('Older entry')
  const trigger = screen.getByRole('button', { name: 'Filter by region' })
  await user.click(trigger)
  const picker = screen.getByRole('dialog', { name: 'Filter by region' })
  expect(within(picker).getAllByRole('button', { pressed: false }).length).toBeGreaterThan(20)
  await user.click(within(picker).getByRole('button', { name: 'Left shoulder' }))
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  expect(trigger).toHaveFocus()
  expect(screen.getByRole('img', { name: 'Symptom severity' })).toBeInTheDocument()
  // The filtered list arrives through the live query, some time after the click resolves.
  await waitFor(() => expect(screen.queryByText('Newer entry')).not.toBeInTheDocument())
  expect(screen.queryByRole('link', { name: /export/i })).not.toBeInTheDocument()
})

it('should_leaveFiltersUnchanged_when_theIssuePickerIsCancelled', async () => {
  render(<MemoryRouter><SymptomDiaryPage /></MemoryRouter>)
  await screen.findByText('Older entry')
  const trigger = screen.getByRole('button', { name: 'Filter by issue' })
  await userEvent.click(trigger)
  expect(screen.getByRole('dialog', { name: 'Filter by issue' })).toBeInTheDocument()
  await userEvent.keyboard('{Escape}')
  expect(trigger).toHaveFocus()
  expect(screen.getByText('Older entry')).toBeInTheDocument()
  expect(screen.getByText('Newer entry')).toBeInTheDocument()
})

it('should_hideIssueDeletionUntilMoreIsOpened_when_anIssueIsListed', async () => {
  await seedIssue({ id: '018f0000-0000-7000-8000-000000000020', title: 'Menu issue', openedOn: '2026-09-20' })
  render(<MemoryRouter><SymptomDiaryPage /></MemoryRouter>)
  await screen.findByText('Menu issue')
  expect(screen.queryByRole('button', { name: 'Delete issue' })).not.toBeInTheDocument()
  const more = screen.getByRole('button', { name: 'More for Menu issue' })
  await userEvent.click(more)
  expect(screen.getByRole('dialog', { name: 'Menu issue' })).toBeInTheDocument()
  await userEvent.click(screen.getByRole('button', { name: 'Delete issue' }))
  expect(screen.getByText('Delete this issue?')).toBeInTheDocument()
  expect(deleteIssue).not.toHaveBeenCalled()
  await userEvent.click(screen.getByRole('button', { name: 'Keep' }))
  expect(screen.getByRole('button', { name: 'Delete issue' })).toBeInTheDocument()
  await userEvent.keyboard('{Escape}')
  expect(more).toHaveFocus()
})


it('should_focusKeepThenDeleteThenTheHeading_when_anIssueIsDeleted', async () => {
  await seedIssue({ id: newer.issueId, title: 'Shoulder issue', openedOn: '2026-09-20' })
  vi.mocked(deleteIssue).mockImplementationOnce(async (id) => { await db.symptomIssues.delete(id) })
  render(<MemoryRouter><SymptomDiaryPage /></MemoryRouter>)
  const user = userEvent.setup()
  await user.click(await screen.findByRole('button', { name: 'More for Shoulder issue' }))
  await user.click(screen.getByRole('button', { name: 'Delete issue' }))
  expect(document.activeElement).toBe(screen.getByRole('button', { name: 'Keep' }))
  await user.click(screen.getByRole('button', { name: 'Keep' }))
  expect(document.activeElement).toBe(screen.getByRole('button', { name: 'Delete issue' }))
  await user.click(screen.getByRole('button', { name: 'Delete issue' }))
  await user.click(screen.getByRole('button', { name: 'Confirm delete' }))
  await vi.waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
  expect(document.activeElement).toBe(screen.getByRole('heading', { name: 'Symptom diary' }))
})

it('should_returnFocusToTheHeading_when_theDeletedEntryUnmounts', async () => {
  const { deleteSymptom } = await import('../features/symptom/writes')
  vi.mocked(deleteSymptom).mockImplementationOnce(async (id) => { await db.symptomEntries.delete(id) })
  render(<MemoryRouter><SymptomDiaryPage /></MemoryRouter>)
  const user = userEvent.setup()
  await user.click(await screen.findByRole('button', { name: /More for Left shoulder/ }))
  await user.click(screen.getByRole('button', { name: 'Delete symptom' }))
  await user.click(screen.getByRole('button', { name: 'Confirm delete' }))
  await vi.waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
  expect(document.activeElement).toBe(screen.getByRole('heading', { name: 'Symptom diary' }))
})
