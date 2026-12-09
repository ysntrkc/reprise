import 'fake-indexeddb/auto'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { db } from '../db/schema'
import { saveSymptom } from '../features/symptom/writes'
import SymptomEditorPage from './SymptomEditorPage'

vi.mock('../features/symptom/writes', () => ({
  saveSymptom: vi.fn().mockResolvedValue('018f0000-0000-7000-8000-000000000001'),
}))

beforeEach(async () => {
  vi.clearAllMocks()
  await db.open()
  await db.symptomEntries.clear()
  await db.symptomIssues.clear()
  await db.workoutSessions.clear()
  await db.exercises.clear()
})

describe('SymptomEditorPage', () => {
  it('should_showSymptomNotFound_when_mirroredRowIsSoftDeleted', async () => {
    // Given
    const deletedId = '018f0000-0000-7000-8000-000000000001'
    await db.symptomEntries.put({
      id: deletedId,
      version: 1,
      updatedAt: '2026-09-24T08:00:00Z',
      deletedAt: '2026-09-24T08:00:00Z',
      clientUpdatedAt: null,
      data: {
        id: deletedId,
        occurredOn: '2026-09-23',
        bodyRegion: 'SHOULDER_LEFT',
        severity: 3,
      },
    })

    // When
    render(
      <MemoryRouter initialEntries={[`/stats/symptoms/${deletedId}`]}>
        <Routes>
          <Route path='/stats/symptoms/:id' element={<SymptomEditorPage />} />
          <Route path='/stats/symptoms' element={<p>Symptoms sentinel</p>} />
        </Routes>
      </MemoryRouter>,
    )

    // Then
    expect(await screen.findByText('Symptom not found.')).toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: 'Edit symptom' })).not.toBeInTheDocument()
  })

  it('should_navigateToSymptoms_when_savedSuccessfully', async () => {
    // Given
    const activeId = '018f0000-0000-7000-8000-000000000002'
    await db.symptomEntries.put({
      id: activeId,
      version: 1,
      updatedAt: '2026-09-23T08:00:00Z',
      deletedAt: null,
      clientUpdatedAt: null,
      data: {
        id: activeId,
        occurredOn: '2026-09-23',
        bodyRegion: 'SHOULDER_LEFT',
        severity: 3,
      },
    })
    const user = userEvent.setup()
    render(
      <MemoryRouter initialEntries={[`/stats/symptoms/${activeId}`]}>
        <Routes>
          <Route path='/stats/symptoms/:id' element={<SymptomEditorPage />} />
          <Route path='/stats/symptoms' element={<p>Symptoms sentinel</p>} />
        </Routes>
      </MemoryRouter>,
    )
    const saveButton = await screen.findByRole('button', { name: 'Save symptom' })

    // When
    await user.click(saveButton)

    // Then
    expect(saveSymptom).toHaveBeenCalled()
    expect(await screen.findByText('Symptoms sentinel')).toBeInTheDocument()
  })

  it('should_navigateToSymptoms_when_cancelButtonClicked', async () => {
    // Given
    const activeId = '018f0000-0000-7000-8000-000000000003'
    await db.symptomEntries.put({
      id: activeId,
      version: 1,
      updatedAt: '2026-09-23T08:00:00Z',
      deletedAt: null,
      clientUpdatedAt: null,
      data: {
        id: activeId,
        occurredOn: '2026-09-23',
        bodyRegion: 'SHOULDER_LEFT',
        severity: 3,
      },
    })
    const user = userEvent.setup()
    render(
      <MemoryRouter initialEntries={[`/stats/symptoms/${activeId}`]}>
        <Routes>
          <Route path='/stats/symptoms/:id' element={<SymptomEditorPage />} />
          <Route path='/stats/symptoms' element={<p>Symptoms sentinel</p>} />
        </Routes>
      </MemoryRouter>,
    )
    const cancelButton = await screen.findByRole('button', { name: 'Cancel' })

    // When
    await user.click(cancelButton)

    // Then
    expect(await screen.findByText('Symptoms sentinel')).toBeInTheDocument()
  })

  it('should_showSymptomNotFound_when_rowDoesNotExist', async () => {
    // Given/When
    render(
      <MemoryRouter initialEntries={['/stats/symptoms/018f0000-0000-7000-8000-000000000099']}>
        <Routes>
          <Route path='/stats/symptoms/:id' element={<SymptomEditorPage />} />
          <Route path='/stats/symptoms' element={<p>Symptoms sentinel</p>} />
        </Routes>
      </MemoryRouter>,
    )

    // Then
    expect(await screen.findByText('Symptom not found.')).toBeInTheDocument()
  })
})
