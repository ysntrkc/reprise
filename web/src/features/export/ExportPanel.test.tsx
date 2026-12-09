import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import type { ApiClient } from '../../api/client'
import { TOUCH_MIN_CLASS } from '../../components/ui/touch'
import ExportPanel from './ExportPanel'
import { buildExportPath } from './download'

function clientReturning(
  value: { blob: Blob; filename: string | null } = {
    blob: new Blob(['history']),
    filename: 'reprise-sessions.csv',
  },
): ApiClient & {
  download: ReturnType<typeof vi.fn>
  request: ReturnType<typeof vi.fn>
} {
  return {
    download: vi.fn().mockResolvedValue(value),
    request: vi.fn().mockRejectedValue(new Error('wrong path')),
  } as never
}

describe('buildExportPath', () => {
  it('should_includeOnlyChosenParameters_when_buildingTheRequestPath', () => {
    // given / when
    const path = buildExportPath({
      resource: 'sessions',
      format: 'CSV',
      profile: 'SUMMARY',
      from: '2026-06-01',
      to: '2026-08-10',
    })

    // then
    expect(path).toBe(
      '/export/sessions?format=CSV&profile=SUMMARY&from=2026-06-01&to=2026-08-10',
    )
  })

  it('should_omitProfileAndEmptyDates_when_pdfIsChosen', () => {
    // given / when
    const path = buildExportPath({
      resource: 'sessions',
      format: 'PDF',
      profile: 'FULL',
      from: '',
      to: '',
    })

    // then
    expect(path).toBe('/export/sessions?format=PDF')
  })

  it('should_buildSymptomPath_when_symptomsRequested', () => {
    // given / when
    const path = buildExportPath({
      resource: 'symptoms',
      format: 'PDF',
      profile: 'FULL',
      from: '2026-09-01',
      to: '',
    })

    // then
    expect(path).toBe('/export/symptoms?format=PDF&from=2026-09-01')
  })

  it('should_buildMeasurementPath_when_measurementsRequested', () => {
    // given / when
    const path = buildExportPath({
      resource: 'measurements',
      format: 'CSV',
      profile: 'FULL',
      from: '',
      to: '',
    })

    // then
    expect(path).toBe('/export/measurements?format=CSV')
  })

  it('should_omitProfile_when_downloadingSymptoms', () => {
    // given / when
    const path = buildExportPath({
      resource: 'symptoms',
      format: 'CSV',
      profile: 'FULL',
      from: '',
      to: '',
    })

    // then
    expect(path).toBe('/export/symptoms?format=CSV')
  })
})

describe('ExportPanel', () => {
  it('should_offerCsvJsonAndPdf_when_choosingAFormat', () => {
    // given / when
    render(<ExportPanel apiClient={clientReturning()} save={vi.fn()} />)

    // then
    const format = screen.getByRole('group', { name: 'Format' })
    expect(format).toContainElement(screen.getByRole('button', { name: 'CSV' }))
    expect(format).toContainElement(screen.getByRole('button', { name: 'JSON' }))
    expect(format).toContainElement(screen.getByRole('button', { name: 'PDF' }))
  })

  it('should_offerProfilesWithFullPreselected_when_csvOrJsonIsChosen', async () => {
    // given
    const user = userEvent.setup()
    render(<ExportPanel apiClient={clientReturning()} save={vi.fn()} />)

    // then
    expect(screen.getByRole('button', { name: 'Full' })).toHaveAttribute('aria-pressed', 'true')

    // when
    await user.click(screen.getByRole('button', { name: 'JSON' }))

    // then
    expect(screen.getByRole('button', { name: 'Full' })).toHaveAttribute('aria-pressed', 'true')
    expect(screen.getByRole('button', { name: 'Summary' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Full' })).toBeInTheDocument()
  })

  it('should_removeTheProfileSelector_when_pdfIsChosen', async () => {
    // given
    const user = userEvent.setup()
    render(<ExportPanel apiClient={clientReturning()} save={vi.fn()} />)

    // when
    await user.click(screen.getByRole('button', { name: 'PDF' }))

    // then
    expect(screen.queryByRole('group', { name: 'Profile' })).not.toBeInTheDocument()
  })

  it('should_requestExactlyTheChosenParameters_when_downloadingCsv', async () => {
    // given
    const user = userEvent.setup()
    const apiClient = clientReturning()
    const save = vi.fn()
    render(<ExportPanel apiClient={apiClient} save={save} />)

    // when
    await user.click(screen.getByRole('button', { name: 'Summary' }))
    await user.type(screen.getByLabelText('From'), '2026-06-01')
    await user.type(screen.getByLabelText('To'), '2026-08-10')
    await user.click(screen.getByRole('button', { name: 'Download history' }))

    // then
    expect(apiClient.download.mock.calls).toEqual([
      ['/export/sessions?format=CSV&profile=SUMMARY&from=2026-06-01&to=2026-08-10'],
    ])
    expect(save).toHaveBeenCalledWith(expect.any(Blob), 'reprise-sessions.csv')
  })

  it('should_omitProfileAndEmptyDates_when_downloadingPdf', async () => {
    // given
    const user = userEvent.setup()
    const apiClient = clientReturning()
    render(<ExportPanel apiClient={apiClient} save={vi.fn()} />)

    // when
    await user.click(screen.getByRole('button', { name: 'PDF' }))
    await user.click(screen.getByRole('button', { name: 'Download history' }))

    // then
    expect(apiClient.download.mock.calls).toEqual([['/export/sessions?format=PDF']])
  })

  it('should_fallBackToCsv_when_switchingToMeasurementsWithPdfChosen', async () => {
    // given: PDF chosen for sessions
    const user = userEvent.setup()
    const apiClient = clientReturning()
    render(<ExportPanel apiClient={apiClient} save={vi.fn()} />)
    await user.click(screen.getByRole('button', { name: 'PDF' }))

    // when: measurements, which have no PDF, are chosen and downloaded
    await user.click(screen.getByRole('button', { name: 'Measurements' }))
    await user.click(screen.getByRole('button', { name: 'Download history' }))

    // then: the request asks for CSV, never the PDF the API refuses
    expect(apiClient.download.mock.calls).toEqual([['/export/measurements?format=CSV']])
  })

  it('should_downloadSymptomsThroughTheApiClient_when_theTokenRefreshes', async () => {
    // given
    const user = userEvent.setup()
    const apiClient = clientReturning({
      blob: new Blob(['symptom pdf']),
      filename: 'reprise-symptoms-2026-09-01_all.pdf',
    })
    const save = vi.fn()
    render(<ExportPanel apiClient={apiClient} save={save} />)

    // when: select Symptoms
    await user.click(screen.getByRole('button', { name: 'Symptoms' }))

    // then: CSV, JSON, PDF are available and Profile is absent
    const formatSelect = screen.getByRole('group', { name: 'Format' })
    expect(formatSelect).toContainElement(screen.getByRole('button', { name: 'CSV' }))
    expect(formatSelect).toContainElement(screen.getByRole('button', { name: 'JSON' }))
    expect(formatSelect).toContainElement(screen.getByRole('button', { name: 'PDF' }))
    expect(screen.queryByRole('group', { name: 'Profile' })).not.toBeInTheDocument()

    // when: choose PDF and date
    await user.click(screen.getByRole('button', { name: 'PDF' }))
    await user.type(screen.getByLabelText('From'), '2026-09-01')
    await user.click(screen.getByRole('button', { name: 'Download history' }))

    // then: apiClient.download was called and save got the filename from the server
    expect(apiClient.download.mock.calls).toEqual([['/export/symptoms?format=PDF&from=2026-09-01']])
    expect(save).toHaveBeenCalledWith(expect.any(Blob), 'reprise-symptoms-2026-09-01_all.pdf')
    expect(apiClient.request.mock.calls).toEqual([])
  })

  it('should_omitPdfForMeasurementsAndRestoreProfile_when_switchingResource', async () => {
    // given
    const user = userEvent.setup()
    render(<ExportPanel apiClient={clientReturning()} save={vi.fn()} />)

    // when: select Measurements
    await user.click(screen.getByRole('button', { name: 'Measurements' }))

    // then: PDF absent, Profile absent
    const format = screen.getByRole('group', { name: 'Format' })
    expect(format).toContainElement(screen.getByRole('button', { name: 'CSV' }))
    expect(format).toContainElement(screen.getByRole('button', { name: 'JSON' }))
    expect(screen.queryByRole('button', { name: 'PDF' })).not.toBeInTheDocument()
    expect(screen.queryByRole('group', { name: 'Profile' })).not.toBeInTheDocument()

    // when: switch back to Sessions
    await user.click(screen.getByRole('button', { name: 'Sessions' }))

    // then: profile and PDF are restored
    expect(screen.getByRole('group', { name: 'Profile' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'PDF' })).toBeInTheDocument()
  })

  it('should_resetFormatToCsv_when_switchingToMeasurementsFromPdf', async () => {
    // given
    const user = userEvent.setup()
    render(<ExportPanel apiClient={clientReturning()} save={vi.fn()} />)

    // when: select PDF on Sessions
    await user.click(screen.getByRole('button', { name: 'PDF' }))
    expect(screen.getByRole('button', { name: 'PDF' })).toHaveAttribute('aria-pressed', 'true')

    // and: switch to Measurements
    await user.click(screen.getByRole('button', { name: 'Measurements' }))

    // then: format resets to CSV
    expect(screen.getByRole('button', { name: 'CSV' })).toHaveAttribute('aria-pressed', 'true')
  })

  it('should_useFallbackFilename_when_serverOmitsFilename', async () => {
    // given
    const user = userEvent.setup()
    const apiClient = clientReturning({
      blob: new Blob(['symptom csv']),
      filename: null,
    })
    const save = vi.fn()
    render(<ExportPanel apiClient={apiClient} save={save} />)

    // when
    await user.click(screen.getByRole('button', { name: 'Symptoms' }))
    await user.click(screen.getByRole('button', { name: 'Download history' }))

    // then
    expect(save).toHaveBeenCalledWith(expect.any(Blob), 'reprise-symptoms.csv')
  })

  it('should_showAnErrorAndRestoreTheButton_when_theRequestFails', async () => {
    // given
    const user = userEvent.setup()
    const apiClient = clientReturning()
    apiClient.download.mockRejectedValue(new Error('network unavailable'))
    render(<ExportPanel apiClient={apiClient} save={vi.fn()} />)

    // when
    await user.click(screen.getByRole('button', { name: 'Download history' }))

    // then
    expect(await screen.findByRole('alert')).toHaveTextContent('network unavailable')
    await waitFor(() =>
      expect(screen.getByRole('button', { name: 'Download history' })).toBeEnabled(),
    )
  })

  it('should_showErrorAndReenableButton_when_symptomDownloadFails', async () => {
    // given
    const user = userEvent.setup()
    const apiClient = clientReturning()
    apiClient.download.mockRejectedValue(new Error('server unreachable'))
    render(<ExportPanel apiClient={apiClient} save={vi.fn()} />)

    // when
    await user.click(screen.getByRole('button', { name: 'Symptoms' }))
    await user.click(screen.getByRole('button', { name: 'Download history' }))

    // then
    expect(await screen.findByRole('alert')).toHaveTextContent('server unreachable')
    await waitFor(() =>
      expect(screen.getByRole('button', { name: 'Download history' })).toBeEnabled(),
    )
  })

  it('should_meetTheTouchFloor_when_renderingInteractiveControls', () => {
    // given / when
    render(<ExportPanel apiClient={clientReturning()} save={vi.fn()} />)

    // then
    expect(screen.getByRole('button', { name: 'Sessions' })).toHaveClass(TOUCH_MIN_CLASS)
    expect(screen.getByRole('button', { name: 'CSV' })).toHaveClass(TOUCH_MIN_CLASS)
    expect(screen.getByRole('button', { name: 'Full' })).toHaveClass(TOUCH_MIN_CLASS)
    expect(screen.getByLabelText('From')).toHaveClass(TOUCH_MIN_CLASS)
    expect(screen.getByLabelText('To')).toHaveClass(TOUCH_MIN_CLASS)
    expect(screen.getByRole('button', { name: 'Download history' })).toHaveClass('min-h-14')
  })
})
