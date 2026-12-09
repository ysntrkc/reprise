import { render, screen, waitFor } from '@testing-library/react'
import { beforeEach, describe, expect, it } from 'vitest'
import { db, SYNC_META_KEY, type MirroredRow } from '../../db/schema'
import { useBalance } from './useBalance'
import type { BalanceWindow } from './balance'

const BENCH = '018f0000-0000-7000-8000-0000000000b1'
const NOW = () => new Date(2026, 8, 29, 12, 0, 0)
const row = (id: string, data: Record<string, unknown>): MirroredRow =>
  ({ id, version: 1, updatedAt: '', deletedAt: null, clientUpdatedAt: null, data })
const benchSession = (id: string, performedOn = '2026-09-29') => row(id, {
  status: 'COMPLETED', performedOn,
  exercises: [{ exerciseId: BENCH, kind: 'STRENGTH', sets: [{ setType: 'WORKING', completed: true }] }],
})

function Probe({ span }: { span: BalanceWindow }) {
  const state = useBalance(span, NOW)
  if (state.status === 'LOADING') return <p>loading</p>
  const chest = state.balance.ranked.find((r) => r.muscle === 'chest')?.setsPerWeek ?? 0
  return <output>{`chest=${String(chest)} pulled=${state.lastPulledAt ?? 'never'}`}</output>
}

beforeEach(async () => {
  await db.open()
  await db.workoutSessions.clear()
  await db.exercises.clear()
  await db.meta.clear()
  await db.exercises.put(row(BENCH, { primaryMuscles: ['chest'], secondaryMuscles: [] }))
})

describe('useBalance', () => {
  it('should_computeFromTheMirror_when_rowsArePresent', async () => {
    // Given
    await db.workoutSessions.put(benchSession('018f0000-0000-7000-8000-000000000001'))
    // When
    render(<Probe span={7} />)
    // Then
    await waitFor(() => expect(screen.getByText('chest=1 pulled=never')).toBeInTheDocument())
  })

  it('should_updateLive_when_aSessionIsAdded', async () => {
    // Given
    render(<Probe span={7} />)
    await waitFor(() => expect(screen.getByText('chest=0 pulled=never')).toBeInTheDocument())
    // When
    await db.workoutSessions.put(benchSession('018f0000-0000-7000-8000-000000000002'))
    // Then
    await waitFor(() => expect(screen.getByText('chest=1 pulled=never')).toBeInTheDocument())
  })

  it('should_reportLastPulledAt_when_syncMetaHasOne', async () => {
    // Given
    await db.meta.put({ key: SYNC_META_KEY, cursor: null, lastPulledAt: '2026-09-29T08:00:00Z', serverTimeOffsetMs: 0 })
    // When
    render(<Probe span={7} />)
    // Then
    await waitFor(() => expect(screen.getByText('chest=0 pulled=2026-09-29T08:00:00Z')).toBeInTheDocument())
  })

  it('should_useTheLocalDay_when_windowIsTwentyEight', async () => {
    // Given a session 27 days back
    await db.workoutSessions.put(benchSession('018f0000-0000-7000-8000-000000000003', '2026-09-02'))
    // When
    render(<Probe span={28} />)
    // Then
    await waitFor(() => expect(screen.getByText('chest=0.25 pulled=never')).toBeInTheDocument())
  })
})
