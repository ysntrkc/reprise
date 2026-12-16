import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { ApiClient } from '../../api/client'
import { parseProblem, ProblemError } from '../../api/problem'
import { TOUCH_MIN_CLASS } from '../../components/ui/touch'
import ImportPreview from './ImportPreview'
import type { ImportPreviewResponse } from './importClient'

const { pullAfterWrite } = vi.hoisted(() => ({ pullAfterWrite: vi.fn() }))

vi.mock('../../db/sync', () => ({ pullAfterWrite }))

const columns = [
  { header: 'Day', samples: ['2026-12-12', '2026-12-14'], mappedColumn: 'performed_on' },
  { header: 'Lift', samples: ['Back squat', 'Bench press'], mappedColumn: null },
  { header: 'Kilos', samples: ['80', '65'], mappedColumn: 'weight_kg' },
  { header: 'Times', samples: ['8', '10'], mappedColumn: null },
]

function response(overrides: Partial<ImportPreviewResponse>): ImportPreviewResponse {
  return {
    profile: 'GENERIC',
    foreign: true,
    rowCount: 0,
    mappedColumns: [],
    ignoredColumns: [],
    rows: [],
    unresolvedNames: [],
    problems: [],
    notices: [],
    ...overrides,
  }
}

const needsMap = response({ columns, needsColumnMap: true })
const previewed = response({
  rowCount: 2,
  rows: [{ session_id: 's-1' }, { session_id: 's-2' }],
  mappedColumns: ['performed_on', 'exercise_name', 'weight_kg'],
  columns: [
    { ...columns[0]!, mappedColumn: 'performed_on' },
    { ...columns[1]!, mappedColumn: 'exercise_name' },
    columns[2]!,
    columns[3]!,
  ],
  needsColumnMap: false,
})

type FakeApi = ApiClient & { request: ReturnType<typeof vi.fn> }

function clientAnswering(...answers: Array<ImportPreviewResponse | Error>): FakeApi {
  const queue = [...answers]
  return {
    request: vi.fn(() => {
      const next = queue.shift() ?? previewed
      return next instanceof Error ? Promise.reject(next) : Promise.resolve(next)
    }),
    download: vi.fn(),
  } as never
}

async function chooseFile(user: ReturnType<typeof userEvent.setup>): Promise<void> {
  await user.upload(
    screen.getByLabelText('History file'),
    new File(['Day,Lift,Kilos,Times'], 'training-log.csv', { type: 'text/csv' }),
  )
}

async function mapStep(user: ReturnType<typeof userEvent.setup>, api: FakeApi) {
  render(<ImportPreview apiClient={api} />)
  await chooseFile(user)
  return screen.findByRole('group', { name: 'CSV column mapping' })
}

function readText(blob: Blob): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader()
    reader.onload = () =>
      typeof reader.result === 'string' ? resolve(reader.result) : reject(new Error('not text'))
    reader.onerror = () => reject(reader.error ?? new Error('unreadable'))
    reader.readAsText(blob)
  })
}

async function mapPart(api: FakeApi, call: number): Promise<unknown> {
  const [, init] = api.request.mock.calls[call] as [string, { body: FormData }]
  const part = init.body.get('columnMap') as File | null
  if (part === null) return null
  return JSON.parse(await readText(part))
}

const previewButton = () => screen.getByRole('button', { name: 'Preview' })

beforeEach(() => {
  vi.clearAllMocks()
  pullAfterWrite.mockResolvedValue(undefined)
})

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('ImportPreview column-map step', () => {
  it('should_showTheMapStepInsteadOfThePreview_when_theServerNeedsAColumnMap', async () => {
    // Given / When
    const user = userEvent.setup()
    const group = await mapStep(user, clientAnswering(needsMap))

    // Then: the file, one labelled picker per header with its samples, and nothing to import yet
    expect(screen.getByRole('heading', { name: 'Map CSV columns' })).toBeInTheDocument()
    expect(screen.getByText('training-log.csv')).toBeInTheDocument()
    expect(screen.getByText('Generic CSV · 4 columns')).toBeInTheDocument()
    for (const column of columns) {
      expect(within(group).getByRole('combobox', { name: column.header })).toBeInTheDocument()
    }
    expect(within(group).getByText('Back squat')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Import history' })).not.toBeInTheDocument()
  })

  it('should_startFromTheServersAutoMap_when_theMapStepOpens', async () => {
    const user = userEvent.setup()
    await mapStep(user, clientAnswering(needsMap))

    expect(screen.getByRole('combobox', { name: 'Day' })).toHaveValue('performed_on')
    expect(screen.getByRole('combobox', { name: 'Lift' })).toHaveValue('')
    expect(screen.getByRole('combobox', { name: 'Kilos' })).toHaveValue('weight_kg')
  })

  it('should_offerChooseColumnTheColumnsAndIgnore_inEveryPicker', async () => {
    const user = userEvent.setup()
    await mapStep(user, clientAnswering(needsMap))

    const options = within(screen.getByRole('combobox', { name: 'Lift' })).getAllByRole('option')
    expect(options.map((option) => option.textContent)).toEqual([
      'Choose column',
      'Date',
      'Exercise name',
      'Set index',
      'Weight (kg)',
      'Reps',
      'Set duration (s)',
      'Distance (km)',
      'Per side',
      'Set type',
      'RIR',
      'RPE',
      'Place',
      'Completed',
      'Session note',
      'Ignore',
    ])
  })

  it('should_disablePreviewAndNameWhatIsMissing_untilDateExerciseAndAMeasureAreMapped', async () => {
    const user = userEvent.setup()
    await mapStep(user, clientAnswering(needsMap))

    expect(previewButton()).toBeDisabled()
    expect(screen.getByRole('status')).toHaveTextContent('Still needed: an exercise name.')

    await user.selectOptions(screen.getByRole('combobox', { name: 'Lift' }), 'exercise_name')

    expect(screen.getByRole('status')).toHaveTextContent('Ready to preview.')
    expect(previewButton()).toBeEnabled()
  })

  it('should_repostTheFileWithTheColumnMap_when_previewIsPressed', async () => {
    // Given
    const user = userEvent.setup()
    const api = clientAnswering(needsMap, previewed)
    await mapStep(user, api)
    await user.selectOptions(screen.getByRole('combobox', { name: 'Lift' }), 'exercise_name')
    await user.selectOptions(screen.getByRole('combobox', { name: 'Times' }), 'ignore')

    // When
    await user.click(previewButton())

    // Then: the same file again, with every chosen header and none of the unchosen
    expect(await screen.findByText('GENERIC file · 2 rows')).toBeInTheDocument()
    expect(api.request.mock.calls).toHaveLength(2)
    const [path, init] = api.request.mock.calls[1] as [string, { body: FormData }]
    expect(path).toBe('/import/sessions')
    expect((init.body.get('file') as File).name).toBe('training-log.csv')
    expect(await mapPart(api, 1)).toEqual({
      Day: 'performed_on',
      Lift: 'exercise_name',
      Kilos: 'weight_kg',
      Times: 'ignore',
    })
    expect(screen.queryByRole('group', { name: 'CSV column mapping' })).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Import history' })).toBeInTheDocument()
  })

  it('should_markBothPickersAndSendNothing_when_oneColumnIsChosenTwice', async () => {
    // Given
    const user = userEvent.setup()
    const api = clientAnswering(needsMap)
    const group = await mapStep(user, api)

    // When: Lift is made a second Date while the rest is complete
    await user.selectOptions(screen.getByRole('combobox', { name: 'Lift' }), 'performed_on')
    await user.selectOptions(screen.getByRole('combobox', { name: 'Times' }), 'exercise_name')

    // Then
    expect(screen.getByRole('combobox', { name: 'Day' })).toBeInvalid()
    expect(screen.getByRole('combobox', { name: 'Lift' })).toBeInvalid()
    expect(screen.getByRole('combobox', { name: 'Kilos' })).toBeValid()
    expect(screen.getByRole('status')).toHaveTextContent(
      'Use different Reprise columns for Day and Lift.',
    )
    expect(previewButton()).toBeDisabled()

    // Even a submit that gets past the disabled button (Enter in a picker) sends nothing
    fireEvent.submit(group.closest('form')!)
    expect(api.request.mock.calls).toHaveLength(1)
  })

  it('should_showTheServersProblemInTheMapStep_when_thePreviewIsRefused', async () => {
    // Given
    const user = userEvent.setup()
    const refusal = new ProblemError(
      parseProblem(400, { title: 'Bad Request', detail: 'Unknown file header "Day" in columnMap' }),
    )
    await mapStep(user, clientAnswering(needsMap, refusal))
    await user.selectOptions(screen.getByRole('combobox', { name: 'Lift' }), 'exercise_name')

    // When
    await user.click(previewButton())

    // Then: still on the map, with the choices kept, so a retry does not start over
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'The file could not be previewed: Unknown file header "Day" in columnMap',
    )
    expect(screen.getByRole('combobox', { name: 'Lift' })).toHaveValue('exercise_name')
    expect(previewButton()).toBeEnabled()
  })

  it('should_stayOnTheMap_when_theServerStillAsksForOne', async () => {
    const user = userEvent.setup()
    await mapStep(user, clientAnswering(needsMap, needsMap))
    await user.selectOptions(screen.getByRole('combobox', { name: 'Lift' }), 'exercise_name')

    await user.click(previewButton())

    await waitFor(() => expect(previewButton()).toBeEnabled())
    expect(screen.getByRole('group', { name: 'CSV column mapping' })).toBeInTheDocument()
  })

  it('should_refuseBeforeSending_when_thereIsNoConnectionOnPreview', async () => {
    // Given: online for the first preview, then the connection drops while the map is open
    const user = userEvent.setup()
    const api = clientAnswering(needsMap)
    await mapStep(user, api)
    await user.selectOptions(screen.getByRole('combobox', { name: 'Lift' }), 'exercise_name')
    vi.stubGlobal('navigator', { ...navigator, onLine: false })

    // When
    await user.click(previewButton())

    // Then: the same refusal the file picker gives, and nothing was sent
    expect(await screen.findByRole('alert')).toHaveTextContent('The file could not be previewed:')
    expect(api.request.mock.calls).toHaveLength(1)
  })

  it('should_offerToEditTheMap_when_aGenericFileWasMappedAutomatically', async () => {
    // Given: the aliases were enough, so the preview opened straight away
    const user = userEvent.setup()
    const api = clientAnswering(previewed, previewed)
    render(<ImportPreview apiClient={api} />)
    await chooseFile(user)
    await screen.findByText('GENERIC file · 2 rows')

    // When
    await user.click(screen.getByRole('button', { name: 'Edit column map' }))

    // Then: the map opens on what the server chose, and re-posts the file when asked
    expect(screen.getByRole('combobox', { name: 'Lift' })).toHaveValue('exercise_name')
    await user.selectOptions(screen.getByRole('combobox', { name: 'Times' }), 'reps')
    await user.click(previewButton())
    await screen.findByRole('button', { name: 'Import history' })
    expect(await mapPart(api, 1)).toEqual({
      Day: 'performed_on',
      Lift: 'exercise_name',
      Kilos: 'weight_kg',
      Times: 'reps',
    })
  })

  it('should_moveFocusToTheMapHeading_when_theMapStepOpens', async () => {
    const user = userEvent.setup()
    await mapStep(user, clientAnswering(needsMap))

    expect(screen.getByRole('heading', { name: 'Map CSV columns' })).toHaveFocus()
  })

  it('should_moveFocusToThePreviewSummary_when_theMapIsAccepted', async () => {
    // Given
    const user = userEvent.setup()
    await mapStep(user, clientAnswering(needsMap, previewed))
    await user.selectOptions(screen.getByRole('combobox', { name: 'Lift' }), 'exercise_name')

    // When: the focused Preview button leaves the page with the map
    await user.click(previewButton())

    // Then
    expect(await screen.findByText('GENERIC file · 2 rows')).toHaveFocus()
  })

  it('should_offerNeitherAnotherImportNorAMapEdit_when_theImportHasCompleted', async () => {
    // Given: a mapped generic file imported once
    const user = userEvent.setup()
    const imported = { created: 2, updated: 0, skipped: 0 } as unknown as ImportPreviewResponse
    render(<ImportPreview apiClient={clientAnswering(previewed, imported)} />)
    await chooseFile(user)
    await user.click(await screen.findByRole('button', { name: 'Import history' }))

    // When
    await screen.findByText('Created 2 · Updated 0 · Skipped 0')

    // Then: the rows carry no session ids, so a second confirm would create every session again
    expect(screen.getByRole('button', { name: 'Import history' })).toBeDisabled()
    expect(screen.queryByRole('button', { name: 'Edit column map' })).not.toBeInTheDocument()
  })

  it('should_holdTheMapEdit_while_theImportRuns', async () => {
    // Given: the confirm has been sent and has not answered
    const user = userEvent.setup()
    const api = clientAnswering(previewed)
    render(<ImportPreview apiClient={api} />)
    await chooseFile(user)
    await screen.findByText('GENERIC file · 2 rows')
    api.request.mockReturnValueOnce(new Promise(() => {}))

    // When
    await user.click(screen.getByRole('button', { name: 'Import history' }))

    // Then
    expect(await screen.findByRole('button', { name: 'Importing…' })).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Edit column map' })).toBeDisabled()
  })

  it('should_notOfferToEditTheMap_when_theFileIsNotAGenericCsv', async () => {
    const user = userEvent.setup()
    render(
      <ImportPreview
        apiClient={clientAnswering(response({ profile: 'STRONG', rowCount: 1, rows: [{ a: 1 }] }))}
      />,
    )

    await chooseFile(user)
    await screen.findByText('STRONG file · 1 rows')

    expect(screen.queryByRole('button', { name: 'Edit column map' })).not.toBeInTheDocument()
  })

  it('should_returnToTheFilePicker_when_theMapIsCancelled', async () => {
    const user = userEvent.setup()
    const api = clientAnswering(needsMap)
    await mapStep(user, api)

    await user.click(screen.getByRole('button', { name: 'Choose another file' }))

    expect(screen.queryByRole('group', { name: 'CSV column mapping' })).not.toBeInTheDocument()
    expect(screen.getByLabelText('History file')).toBeEnabled()
    expect(api.request.mock.calls).toHaveLength(1)
  })

  it('should_clearTheChosenFile_when_theMapIsCancelled', async () => {
    // Given: the map step is open for a chosen file
    const user = userEvent.setup()
    await mapStep(user, clientAnswering(needsMap))

    // When
    await user.click(screen.getByRole('button', { name: 'Choose another file' }))

    // Then: the input holds no file, so choosing that same file again fires a fresh change event
    expect(screen.getByLabelText('History file')).toHaveValue('')
  })

  it('should_meetTheTouchFloor_when_renderingTheMapControls', async () => {
    const user = userEvent.setup()
    await mapStep(user, clientAnswering(needsMap))

    const floor = TOUCH_MIN_CLASS.split(/\s+/)
    for (const picker of screen.getAllByRole('combobox')) expect(picker).toHaveClass(...floor)
    // The footer action is the large 56px button, which replaces the 44px floor
    expect(previewButton()).toHaveClass('min-h-14')
    expect(screen.getByRole('button', { name: 'Choose another file' })).toHaveClass(...floor)
  })

  it('should_markNeedsByIconAndText_notByColourAlone', async () => {
    const user = userEvent.setup()
    await mapStep(user, clientAnswering(needsMap))

    const status = screen.getByRole('status')
    expect(status.querySelector('svg')).not.toBeNull()
    expect(status).toHaveTextContent('Still needed')
  })
})
