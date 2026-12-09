import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import DiaryEntry from './DiaryEntry'
import type { SymptomEntryRow, SymptomIssueRow } from './model'
import { useBrokenLinks } from './queries'
import { deleteSymptom, removeSymptomLink } from './writes'

vi.mock('./queries', () => ({
  useBrokenLinks: vi.fn(),
}))

vi.mock('./writes', () => ({
  deleteSymptom: vi.fn().mockResolvedValue(undefined),
  removeSymptomLink: vi.fn().mockResolvedValue(undefined),
}))

const entry: SymptomEntryRow = {
  id: '018f0000-0000-7000-8000-000000000001',
  occurredOn: '2026-09-23',
  bodyRegion: 'SHOULDER_LEFT',
  severity: 4,
  description: 'Shoulder tightness',
  version: 1,
  updatedAt: '2026-09-23T10:00:00Z',
  issueId: '018f0000-0000-7000-8000-000000000099',
}

const issue: SymptomIssueRow = {
  id: '018f0000-0000-7000-8000-000000000099',
  title: 'Shoulder tendonitis',
  openedOn: '2026-09-20',
  version: 1,
  updatedAt: '2026-09-20T10:00:00Z',
}

const NOT_ACCEPTED_MESSAGE =
  'The server has not accepted a linked record yet. Edit this entry to remove a link.'

beforeEach(() => {
  vi.clearAllMocks()
})

describe('DiaryEntry', () => {
  it('should_onlyShowButtonsForPresentBrokenLinks_when_waitingWithBrokenIssueLink', () => {
    // Given
    vi.mocked(useBrokenLinks).mockReturnValue({
      status: 'broken',
      links: ['issue'],
    })

    // When
    render(
      <MemoryRouter>
        <DiaryEntry entry={entry} issues={[issue]} waiting={true} />
      </MemoryRouter>,
    )

    // Then
    expect(screen.getByRole('button', { name: 'Remove issue link' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Remove session link' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Remove exercise link' })).not.toBeInTheDocument()
  })

  it('should_callRemoveSymptomLink_when_removeIssueLinkClicked', async () => {
    // Given
    const user = userEvent.setup()
    vi.mocked(useBrokenLinks).mockReturnValue({
      status: 'broken',
      links: ['issue'],
    })
    render(
      <MemoryRouter>
        <DiaryEntry entry={entry} issues={[issue]} waiting={true} />
      </MemoryRouter>,
    )

    // When
    await user.click(screen.getByRole('button', { name: 'Remove issue link' }))

    // Then
    expect(removeSymptomLink).toHaveBeenCalledWith(entry.id, 'issue')
  })

  it('should_callDeleteSymptom_when_deleteButtonClicked', async () => {
    // Given
    const user = userEvent.setup()
    vi.mocked(useBrokenLinks).mockReturnValue({ status: 'ok', links: [] })
    render(
      <MemoryRouter>
        <DiaryEntry entry={entry} issues={[issue]} waiting={false} />
      </MemoryRouter>,
    )

    // When
    await user.click(screen.getByRole('button', { name: /More for Left shoulder/ }))
    await user.click(screen.getByRole('button', { name: 'Delete symptom' }))
    await user.click(screen.getByRole('button', { name: 'Confirm delete' }))

    // Then
    expect(deleteSymptom).toHaveBeenCalledWith(entry.id)
  })

  it('should_notCallDelete_when_firstTapOnly', async () => {
    // Given
    const user = userEvent.setup()
    vi.mocked(useBrokenLinks).mockReturnValue({ status: 'ok', links: [] })
    render(
      <MemoryRouter>
        <DiaryEntry entry={entry} issues={[issue]} waiting={false} />
      </MemoryRouter>,
    )

    // When
    await user.click(screen.getByRole('button', { name: /More for Left shoulder/ }))
    await user.click(screen.getByRole('button', { name: 'Delete symptom' }))

    // Then
    expect(deleteSymptom).not.toHaveBeenCalled()
    expect(screen.getByText('Delete this symptom?')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Confirm delete' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Keep' })).toBeInTheDocument()
  })

  it('should_cancelWithoutCallingDelete_when_keepClicked', async () => {
    // Given
    const user = userEvent.setup()
    vi.mocked(useBrokenLinks).mockReturnValue({ status: 'ok', links: [] })
    render(
      <MemoryRouter>
        <DiaryEntry entry={entry} issues={[issue]} waiting={false} />
      </MemoryRouter>,
    )
    await user.click(screen.getByRole('button', { name: /More for Left shoulder/ }))
    await user.click(screen.getByRole('button', { name: 'Delete symptom' }))

    // When
    await user.click(screen.getByRole('button', { name: 'Keep' }))

    // Then
    expect(deleteSymptom).not.toHaveBeenCalled()
    expect(screen.queryByText('Delete this symptom?')).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Delete symptom' })).toBeInTheDocument()
  })

  it('should_disableConfirmButton_when_deleteIsInFlight', async () => {
    // Given
    const user = userEvent.setup()
    let resolveDelete!: () => void
    const pending = new Promise<void>((resolve) => {
      resolveDelete = resolve
    })
    vi.mocked(deleteSymptom).mockReturnValueOnce(pending)
    vi.mocked(useBrokenLinks).mockReturnValue({ status: 'ok', links: [] })
    render(
      <MemoryRouter>
        <DiaryEntry entry={entry} issues={[issue]} waiting={false} />
      </MemoryRouter>,
    )
    await user.click(screen.getByRole('button', { name: /More for Left shoulder/ }))
    await user.click(screen.getByRole('button', { name: 'Delete symptom' }))

    // When
    await user.click(screen.getByRole('button', { name: 'Confirm delete' }))

    // Then
    expect(screen.getByRole('button', { name: 'Confirm delete' })).toBeDisabled()
    resolveDelete()
  })

  it('should_showAlertWithMessage_when_deleteSymptomRejects', async () => {
    // Given
    const user = userEvent.setup()
    vi.mocked(deleteSymptom).mockRejectedValueOnce(new Error('boom'))
    vi.mocked(useBrokenLinks).mockReturnValue({ status: 'ok', links: [] })
    render(
      <MemoryRouter>
        <DiaryEntry entry={entry} issues={[issue]} waiting={false} />
      </MemoryRouter>,
    )

    // When
    await user.click(screen.getByRole('button', { name: /More for Left shoulder/ }))
    await user.click(screen.getByRole('button', { name: 'Delete symptom' }))
    await user.click(screen.getByRole('button', { name: 'Confirm delete' }))

    // Then
    expect(await screen.findByRole('alert')).toHaveTextContent('boom')
  })

  it('should_displayIssueTitle_when_linkedIssueExists', () => {
    // Given
    vi.mocked(useBrokenLinks).mockReturnValue({ status: 'ok', links: [] })

    // When
    render(
      <MemoryRouter>
        <DiaryEntry entry={entry} issues={[issue]} waiting={false} />
      </MemoryRouter>,
    )

    // Then
    expect(screen.getByText('Shoulder tendonitis')).toBeInTheDocument()
    expect(screen.queryByText('Deleted issue')).not.toBeInTheDocument()
  })

  it('should_displayDeletedIssue_when_linkedIssueDoesNotExist', () => {
    // Given
    vi.mocked(useBrokenLinks).mockReturnValue({ status: 'ok', links: [] })

    // When
    render(
      <MemoryRouter>
        <DiaryEntry entry={entry} issues={[]} waiting={false} />
      </MemoryRouter>,
    )

    // Then
    expect(screen.getByText('Deleted issue')).toBeInTheDocument()
    expect(screen.queryByText('Shoulder tendonitis')).not.toBeInTheDocument()
  })

  it('should_showNotAcceptedNotice_when_statusIsNotAcceptedYet', () => {
    // Given
    vi.mocked(useBrokenLinks).mockReturnValue({
      status: 'not-accepted-yet',
      links: [],
    })

    // When
    render(
      <MemoryRouter>
        <DiaryEntry entry={entry} issues={[issue]} waiting={true} />
      </MemoryRouter>,
    )

    // Then
    expect(screen.getByText(NOT_ACCEPTED_MESSAGE)).toBeInTheDocument()
  })

  it('should_notShowNotAcceptedNotice_when_statusIsBroken', () => {
    // Given
    vi.mocked(useBrokenLinks).mockReturnValue({
      status: 'broken',
      links: ['issue'],
    })

    // When
    render(
      <MemoryRouter>
        <DiaryEntry entry={entry} issues={[issue]} waiting={true} />
      </MemoryRouter>,
    )

    // Then
    expect(screen.queryByText(NOT_ACCEPTED_MESSAGE)).not.toBeInTheDocument()
  })
})

it('should_openTheActionSheetAndRestoreFocus_when_moreIsCancelled', async () => {
  vi.mocked(useBrokenLinks).mockReturnValue({ status: 'ok', links: [] })
  render(<MemoryRouter><DiaryEntry entry={entry} issues={[issue]} waiting={false} /></MemoryRouter>)
  expect(screen.queryByRole('button', { name: 'Delete symptom' })).not.toBeInTheDocument()
  const more = screen.getByRole('button', { name: /More for Left shoulder/ })
  await userEvent.click(more)
  expect(screen.getByRole('dialog', { name: /Left shoulder/ })).toBeInTheDocument()
  expect(screen.getByRole('link', { name: 'Edit' })).toHaveAttribute('href', `/stats/symptoms/${entry.id}`)
  await userEvent.keyboard('{Escape}')
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  expect(more).toHaveFocus()
  expect(deleteSymptom).not.toHaveBeenCalled()
})

it('should_makeTheDescriptionAndIssuePartOfTheEditLink_when_anEntryIsShown', () => {
  vi.mocked(useBrokenLinks).mockReturnValue({ status: 'ok', links: [] })
  render(<MemoryRouter><DiaryEntry entry={entry} issues={[issue]} waiting={false} /></MemoryRouter>)
  const edit = screen.getByRole('link', { name: /^Edit Left shoulder/ })
  expect(edit).toContainElement(screen.getByText('Shoulder tightness'))
  expect(edit).toContainElement(screen.getByText('Shoulder tendonitis'))
  expect(edit).toHaveAttribute('href', `/stats/symptoms/${entry.id}`)
  expect(edit).toHaveAccessibleDescription('Left shoulder Severity 4/10 Shoulder tightness Shoulder tendonitis')
  expect(edit).not.toContainElement(screen.getByRole('button', { name: /More for/ }))
})


it('should_focusKeepAndThenDelete_when_theSymptomConfirmationChanges', async () => {
  render(<MemoryRouter><DiaryEntry entry={entry} issues={[issue]} waiting={false} /></MemoryRouter>)
  const user = userEvent.setup()
  await user.click(screen.getByRole('button', { name: /More for/ }))
  await user.click(screen.getByRole('button', { name: 'Delete symptom' }))
  expect(document.activeElement).toBe(screen.getByRole('button', { name: 'Keep' }))
  await user.click(screen.getByRole('button', { name: 'Keep' }))
  expect(document.activeElement).toBe(screen.getByRole('button', { name: 'Delete symptom' }))
})
