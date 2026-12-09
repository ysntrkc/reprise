import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { ApiClient } from '../../api/client'
import { parseProblem, ProblemError } from '../../api/problem'
import { TOUCH_MIN_CLASS } from '../../components/ui/touch'
import ImportPreview from './ImportPreview'
import type { ImportPreviewResponse } from './importClient'

const { pullAfterWrite } = vi.hoisted(() => ({ pullAfterWrite: vi.fn() }))

vi.mock('../../db/sync', () => ({ pullAfterWrite }))

const rows = [
  { session_id: 's-1', performed_on: '2026-09-20', nested: { preserved: true } },
  { session_id: 's-2', unfamiliar_field: 42 },
]

const previewResponse: ImportPreviewResponse = {
  profile: 'FULL',
  foreign: true,
  rowCount: 2,
  mappedColumns: ['Date', 'Exercise Name'],
  ignoredColumns: ['Mood Before', 'Legacy Note'],
  rows,
  unresolvedNames: [
    {
      name: 'Bench',
      suggestions: [
        { exerciseId: 'exercise-1', name: 'Bench Press', confidence: 0.94 },
        { exerciseId: 'exercise-2', name: 'Dumbbell Bench Press', confidence: 0.72 },
      ],
    },
    { name: 'Mystery lift', suggestions: [] },
  ],
  problems: [
    { line: 4, message: 'Weight was not a number' },
    { line: 9, message: 'Date was missing' },
  ],
  notices: [],
}

type FakeApi = ApiClient & {
  request: ReturnType<typeof vi.fn>
  download: ReturnType<typeof vi.fn>
}

function clientReturning(
  previewValue: ImportPreviewResponse = previewResponse,
  result = { created: 2, updated: 1, skipped: 3 },
  download = vi.fn(),
): FakeApi {
  return {
    request: vi.fn((path: string) => {
      if (path === '/import/sessions') return Promise.resolve(previewValue)
      if (path === '/import/sessions/confirm') return Promise.resolve(result)
      return Promise.reject(new Error(`Unexpected path: ${path}`))
    }),
    download,
  } as never
}

async function chooseFile(user: ReturnType<typeof userEvent.setup>): Promise<void> {
  await user.upload(
    screen.getByLabelText('History file'),
    new File(['session_id,performed_on'], 'history.csv', { type: 'text/csv' }),
  )
  await screen.findByText('FULL file · 2 rows')
}

function confirmCalls(api: FakeApi): unknown[][] {
  return api.request.mock.calls.filter(([path]) => path === '/import/sessions/confirm')
}

beforeEach(() => {
  vi.clearAllMocks()
  pullAfterWrite.mockResolvedValue(undefined)
})

describe('ImportPreview', () => {
  it('should_showInformationalNotices_when_theServerExplainsImportDecisions', async () => {
    // Given
    const user = userEvent.setup()
    const notices = [
      { performedOn: '2026-09-20', message: 'Status defaults to completed.' },
      { performedOn: '2026-09-21', message: 'Kind inferred as cardio.' },
    ]
    render(<ImportPreview apiClient={clientReturning({ ...previewResponse, notices })} />)

    // When
    await chooseFile(user)

    // Then
    const heading = screen.getByText('What the import will do')
    expect(heading.parentElement).toHaveClass('text-ink-dim')
    expect(heading.parentElement).not.toHaveClass('border-warn')
    expect(screen.getByText('2026-09-20: Status defaults to completed.')).toBeInTheDocument()
    expect(screen.getByText('2026-09-21: Kind inferred as cardio.')).toBeInTheDocument()
  })

  it('should_showTheReopenWindowWarning_when_theServerSaysConfirmWouldBeRefused', async () => {
    // Given: the notice the API adds for a session the file would reopen after its 48 hours
    const user = userEvent.setup()
    const message =
      'Completed more than 48 hours ago; this file would change its completion, so confirm will be ' +
      'refused. Remove this session from the file or keep its original completed_at.'
    const notices = [{ performedOn: '2026-09-20', message }]
    render(<ImportPreview apiClient={clientReturning({ ...previewResponse, notices })} />)

    // When
    await chooseFile(user)

    // Then
    expect(screen.getByText(`2026-09-20: ${message}`)).toBeInTheDocument()
  })

  it('should_showAFileWideNoticeWithoutADate_when_theServerSendsNone', async () => {
    // Given: the unit notice for a Strong file belongs to the file, not to a day
    const user = userEvent.setup()
    const message = 'Strong does not record the unit; weights were read as lb.'
    const notices = [{ performedOn: null, message }]
    render(<ImportPreview apiClient={clientReturning({ ...previewResponse, notices })} />)

    // When
    await chooseFile(user)

    // Then
    expect(screen.getByText(message)).toBeInTheDocument()
    expect(screen.queryByText(/null/)).not.toBeInTheDocument()
  })

  it('should_omitTheNoticeHeading_when_anOlderServerOmitsNotices', async () => {
    // Given
    const user = userEvent.setup()
    render(<ImportPreview apiClient={clientReturning({ ...previewResponse, notices: undefined })} />)

    // When
    await chooseFile(user)

    // Then
    expect(screen.queryByText('What the import will do')).not.toBeInTheDocument()
  })

  it('should_previewWithoutConfirming_when_aFileIsChosen', async () => {
    const user = userEvent.setup()
    const api = clientReturning()
    render(<ImportPreview apiClient={api} />)

    await chooseFile(user)

    const [previewPath, previewInit] = api.request.mock.calls[0] as [string, RequestInit]
    expect(previewPath).toBe('/import/sessions')
    expect(previewInit.method).toBe('POST')
    expect(previewInit.body).toBeInstanceOf(FormData)
    const uploaded = (previewInit.body as FormData).get('file')
    expect(uploaded).toBeInstanceOf(File)
    expect((uploaded as File).name).toBe('history.csv')
    expect(confirmCalls(api)).toHaveLength(0)
  })

  it('should_offerSkipForEveryUnresolvedName_includingOneWithoutSuggestions', async () => {
    const user = userEvent.setup()
    render(<ImportPreview apiClient={clientReturning()} />)

    await chooseFile(user)

    expect(screen.getByRole('radio', { name: 'Skip Bench' })).toBeInTheDocument()
    expect(screen.getByRole('radio', { name: 'Skip Mystery lift' })).toBeInTheDocument()
  })

  it('should_showTheMatchAsAPercentage_when_aNameHasSuggestions', async () => {
    // given/when: the server sends word_similarity's fraction of one, not a percentage
    const user = userEvent.setup()
    render(<ImportPreview apiClient={clientReturning()} />)

    await chooseFile(user)

    // then
    expect(screen.getByText(/Link to Bench Press \(94% match\)/)).toBeInTheDocument()
    expect(screen.getByText(/Link to Dumbbell Bench Press \(72% match\)/)).toBeInTheDocument()
  })

  it('should_offerCreateAndSkipButNoLink_when_aNameHasNoSuggestions', async () => {
    const user = userEvent.setup()
    render(<ImportPreview apiClient={clientReturning()} />)

    await chooseFile(user)

    const block = screen.getByRole('group', { name: 'Mystery lift' })
    expect(block).toHaveTextContent('Create as a custom exercise')
    expect(block).toHaveTextContent('Skip')
    expect(block).not.toHaveTextContent(/Link to/)
  })

  it('should_showIgnoredColumns_when_theFileIsForeign', async () => {
    const user = userEvent.setup()
    render(<ImportPreview apiClient={clientReturning()} />)

    await chooseFile(user)

    expect(screen.getByText('Ignored columns: Mood Before, Legacy Note')).toBeInTheDocument()
    expect(screen.getByText('Mapped columns: Date, Exercise Name')).toBeInTheDocument()
  })

  it('should_showEveryParseProblemWithItsLineNumber_when_previewing', async () => {
    const user = userEvent.setup()
    render(<ImportPreview apiClient={clientReturning()} />)

    await chooseFile(user)

    expect(screen.getByText('Line 4: Weight was not a number')).toBeInTheDocument()
    expect(screen.getByText('Line 9: Date was missing')).toBeInTheDocument()
  })

  it('should_keepImportDisabledUntilEveryNameIsAnswered_withoutPreselectingADecision', async () => {
    const user = userEvent.setup()
    render(<ImportPreview apiClient={clientReturning()} />)
    await chooseFile(user)

    const button = screen.getByRole('button', { name: 'Import history' })
    expect(screen.getAllByRole('radio').every((radio) => !(radio as HTMLInputElement).checked)).toBe(true)
    expect(button).toBeDisabled()
    expect(screen.getByText('Choose what to do with every unresolved exercise name.')).toBeInTheDocument()

    await user.click(screen.getByRole('radio', { name: 'Link Bench to Bench Press' }))
    expect(button).toBeDisabled()
    await user.click(screen.getByRole('radio', { name: 'Skip Mystery lift' }))
    expect(button).toBeEnabled()
  })

  it('should_sendOpaqueRowsAndOneDecisionPerName_then_pullTheMirror_when_importIsPressed', async () => {
    const user = userEvent.setup()
    const api = clientReturning()
    render(<ImportPreview apiClient={api} />)
    await chooseFile(user)

    await user.click(screen.getByRole('radio', { name: 'Link Bench to Bench Press' }))
    await user.click(screen.getByRole('radio', { name: 'Create Mystery lift as a custom exercise' }))
    expect(confirmCalls(api)).toHaveLength(0)

    await user.click(screen.getByRole('button', { name: 'Import history' }))

    await waitFor(() => expect(confirmCalls(api)).toHaveLength(1))
    const [, init] = confirmCalls(api)[0] as [string, RequestInit]
    expect(typeof init.body).toBe('string')
    expect(JSON.parse(init.body as string)).toEqual({
      rows,
      decisions: [
        { name: 'Bench', action: 'LINK', exerciseId: 'exercise-1' },
        { name: 'Mystery lift', action: 'CREATE' },
      ],
    })
    expect(pullAfterWrite).toHaveBeenCalledOnce()
    expect(await screen.findByText('Created 2 · Updated 1 · Skipped 3')).toBeInTheDocument()
  })

  it('should_showTheErrorAndRestoreTheButton_when_confirmFails', async () => {
    const user = userEvent.setup()
    const api = clientReturning()
    render(<ImportPreview apiClient={api} />)
    await chooseFile(user)
    api.request.mockRejectedValueOnce(new Error('Import service unavailable'))
    await user.click(screen.getByRole('radio', { name: 'Skip Bench' }))
    await user.click(screen.getByRole('radio', { name: 'Skip Mystery lift' }))

    await user.click(screen.getByRole('button', { name: 'Import history' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('Import service unavailable')
    await waitFor(() => expect(screen.getByRole('button', { name: 'Import history' })).toBeEnabled())
    expect(pullAfterWrite).not.toHaveBeenCalled()
  })

  it('should_showTheNamedSession_when_confirmIsRefusedByTheReopenWindow', async () => {
    // Given: the 422 the API answers, whose detail names the offending session
    const user = userEvent.setup()
    const api = clientReturning()
    render(<ImportPreview apiClient={api} />)
    await chooseFile(user)
    const detail =
      'Session 2026-09-20 (id 018f2c00-0000-7000-8000-0000000000bb) was completed more than 48 ' +
      'hours ago and cannot be reopened by an import; nothing was imported.'
    api.request.mockRejectedValueOnce(
      new ProblemError(parseProblem(422, { title: 'Business rule violation', detail })),
    )
    await user.click(screen.getByRole('radio', { name: 'Skip Bench' }))
    await user.click(screen.getByRole('radio', { name: 'Skip Mystery lift' }))

    // When
    await user.click(screen.getByRole('button', { name: 'Import history' }))

    // Then
    expect(await screen.findByRole('alert')).toHaveTextContent(detail)
  })

  it('should_clearTheChosenFile_when_thePreviewFails', async () => {
    // given: the preview refuses the upload
    const user = userEvent.setup()
    const api = clientReturning()
    api.request.mockRejectedValueOnce(new Error('Preview service unavailable'))
    render(<ImportPreview apiClient={api} />)

    // when
    await user.upload(
      screen.getByLabelText('History file'),
      new File(['session_id,performed_on'], 'history.csv', { type: 'text/csv' }),
    )

    // then: the input holds no file, so choosing that same file again fires a fresh change event.
    // Left populated, a retry of the identical file changes nothing and the panel looks dead.
    expect(await screen.findByRole('alert')).toHaveTextContent('Preview service unavailable')
    expect(screen.getByLabelText('History file')).toHaveValue('')
  })

  it('should_offerBothTemplatesAndExplainForeignFiles_beforeTheFileInput', async () => {
    // Given
    const user = userEvent.setup()
    const download = vi.fn()
    const api = clientReturning(undefined, undefined, download)
    download
      .mockResolvedValueOnce({
        blob: new Blob(['csv']),
        filename: 'reprise-session-template.csv',
      })
      .mockResolvedValueOnce({
        blob: new Blob(['json']),
        filename: 'reprise-session-template.json',
      })
    vi.spyOn(URL, 'createObjectURL').mockReturnValue('blob:template')
    vi.spyOn(URL, 'revokeObjectURL').mockImplementation(() => undefined)
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined)

    // When
    render(<ImportPreview apiClient={api} />)

    // Then: guidance precedes the input in document order
    const csv = screen.getByRole('button', { name: 'Download CSV template' })
    const json = screen.getByRole('button', { name: 'Download JSON template' })
    const input = screen.getByLabelText('History file')
    expect(csv.compareDocumentPosition(input) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    expect(json.compareDocumentPosition(input) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    expect(
      screen.getByText(
        'The file may also be a foreign export; recognised columns are matched by name.',
      ),
    ).toBeInTheDocument()

    await user.click(csv)
    await user.click(json)

    expect(download).toHaveBeenNthCalledWith(
      1,
      '/export/sessions/template?format=csv',
    )
    expect(download).toHaveBeenNthCalledWith(
      2,
      '/export/sessions/template?format=json',
    )
  })

  it('should_meetTheTouchFloor_when_renderingInteractiveControls', async () => {
    const user = userEvent.setup()
    render(<ImportPreview apiClient={clientReturning()} />)
    const file = screen.getByLabelText('History file')
    expect(file).toHaveClass(...TOUCH_MIN_CLASS.split(/\s+/))

    await chooseFile(user)

    expect(screen.getByRole('button', { name: 'Import history' })).toHaveClass(
      ...TOUCH_MIN_CLASS.split(/\s+/),
    )
    for (const radio of screen.getAllByRole('radio')) {
      expect(radio.closest('label')).toHaveClass(...TOUCH_MIN_CLASS.split(/\s+/))
    }
  })
})
