import { render, screen } from '@testing-library/react'
import { beforeEach, describe, expect, it } from 'vitest'
import type { components } from '../api/types'
import { db } from '../db/schema'
import ConflictBanner from './ConflictBanner'

const payload = {
  id: '018f0000-0000-7000-8000-000000000001',
  occurredOn: '2026-09-23',
  bodyRegion: 'SHOULDER_LEFT',
  severity: 4,
  description: 'Sharp on pressing\nPrivate second line',
} satisfies components['schemas']['SymptomEntryPayload']

const issuePayload = {
  id: '018f0000-0000-7000-8000-000000000002',
  title: 'Shoulder recovery',
  bodyRegion: 'SHOULDER_LEFT',
  openedOn: '2026-09-23',
} satisfies components['schemas']['SymptomIssuePayload']

beforeEach(async () => {
  await db.open()
  await db.conflicts.clear()
})

describe('symptom conflict banner', () => {
  it('should_renderAShortSummaryForBothCopies_when_aSymptomConflicts', async () => {
    // Given
    await db.conflicts.put({
      entityType: 'SYMPTOM_ENTRY',
      entityId: payload.id,
      operation: 'UPSERT',
      reason: 'VERSION_MISMATCH',
      serverVersion: 2,
      localPayload: payload,
      serverPayload: { ...payload, severity: 5 },
      raisedAt: '2026-09-23T12:00:00Z',
    })

    // When
    render(<ConflictBanner />)

    // Then
    expect(await screen.findByText(/Yours:.*4\/10/)).toBeInTheDocument()
    expect(screen.getByText(/On the server:.*5\/10/)).toBeInTheDocument()
    expect(screen.queryByText(/Private second line/)).not.toBeInTheDocument()
    expect(screen.queryByText(/"bodyRegion"/)).not.toBeInTheDocument()
  })

  it('should_renderAShortSummaryForBothCopies_when_anIssueConflicts', async () => {
    // Given
    await db.conflicts.put({
      entityType: 'SYMPTOM_ISSUE',
      entityId: issuePayload.id,
      operation: 'UPSERT',
      reason: 'VERSION_MISMATCH',
      serverVersion: 2,
      localPayload: issuePayload,
      serverPayload: { ...issuePayload, resolvedOn: '2026-09-24' },
      raisedAt: '2026-09-23T12:00:00Z',
    })

    // When
    render(<ConflictBanner />)

    // Then
    const yoursText = /Yours:.*Shoulder recovery.*Left shoulder.*Open/
    const serverText = /On the server:.*Shoulder recovery.*Left shoulder.*Resolved/
    expect(await screen.findByText(yoursText)).toBeInTheDocument()
    expect(screen.getByText(serverText)).toBeInTheDocument()
    expect(screen.queryByText(/"title"/)).not.toBeInTheDocument()
    expect(screen.queryByText(/"bodyRegion"/)).not.toBeInTheDocument()
  })
})
