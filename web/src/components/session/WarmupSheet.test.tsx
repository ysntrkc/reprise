import { createRef } from 'react'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import { tier } from '../../features/progression/step'
import { warmupRungs } from '../../features/session/warmups'
import type { RackEntry } from '../../features/equipment/model'
import WarmupSheet from './WarmupSheet'

const rungs = [{ weightKg: 20, reps: 10 }, { weightKg: 30, reps: 5 }]
const props = { rungs, workingKg: 80, barKg: 20, placeName: 'Iron Vault', rack: null, returnFocus: createRef<HTMLButtonElement>(), onClose: vi.fn(), onAdd: vi.fn(), maxSets: 100 }

describe('WarmupSheet', () => {
  it('should_showPlateNumbersWithoutUnitSuffixes_when_theBarbellRackIsDescribed', () => {
    const rack: RackEntry = { kind: 'BARBELL', baseKg: 20, plates: [{ sizeKg: 15, count: 2 }, { sizeKg: 10, count: 2 }, { sizeKg: 2.5, count: 2 }],
      exclusions: [], additions: [], mode: 'COUNT', implementCount: 1, stepKg: null, minKg: null, maxKg: null }
    render(<WarmupSheet {...props} rack={rack} rungs={[{ weightKg: 20, reps: 10 }, { weightKg: 40, reps: 5 }, { weightKg: 55, reps: 3 }, { weightKg: 31, reps: 2 }]} />)
    const rows = within(screen.getByRole('list', { name: 'Warm-up sets' })).getAllByRole('listitem')
    expect(within(rows[0]!).getByText('Empty bar')).toBeInTheDocument()
    expect(within(rows[1]!).getByText('10 per side')).toBeInTheDocument()
    expect(within(rows[2]!).getByText('15 · 2.5 per side')).toBeInTheDocument()
    expect(within(rows[3]!).queryByText(/per side/)).not.toBeInTheDocument()
  })

  it('should_omitThePlateCaption_when_noPlatesAreListed', async () => {
    const rack: RackEntry = { kind: 'BARBELL', baseKg: 0, plates: [], exclusions: [], additions: [], mode: 'COUNT', implementCount: 1, stepKg: null, minKg: null, maxKg: null }
    render(<WarmupSheet {...props} rack={rack} />)
    await userEvent.clear(screen.getByLabelText('Warm-up 1 weight'))
    await userEvent.type(screen.getByLabelText('Warm-up 1 weight'), '0')
    const row = within(screen.getByRole('list', { name: 'Warm-up sets' })).getAllByRole('listitem')[0]!
    expect(within(row).queryByText(/per side/)).not.toBeInTheDocument()
  })

  it('should_enableConfirmAndSaveStorableRungs_when_theRackHasMicroplates', async () => {
    const rack: RackEntry = { kind: 'BARBELL', baseKg: 20, plates: [{ sizeKg: 0.0625, count: 100 }], exclusions: [], additions: [], mode: 'PLENTIFUL', implementCount: 1, stepKg: 0.125, minKg: null, maxKg: null }
    const resolved = tier({ baseKg: 79.9, bodyweight: false, perSide: false, equipment: 'barbell', unit: 'kg',
      place: { id: 'gym', name: 'Gym', rack: [rack] }, exerciseId: 'bench', sessions: [] })
    const generated = warmupRungs(79.9, { barKg: 20, tier: resolved })
    const onAdd = vi.fn()
    render(<WarmupSheet {...props} rungs={generated} rack={rack} workingKg={79.9} onAdd={onAdd} />)
    const confirm = screen.getByRole('button', { name: 'Add 4 warm-up sets' })
    expect(confirm).toBeEnabled()
    await userEvent.click(confirm)
    expect(onAdd).toHaveBeenCalledWith([
      { weightKg: 20, reps: 10 }, { weightKg: 31.88, reps: 5 }, { weightKg: 47.88, reps: 3 }, { weightKg: 63.88, reps: 2 },
    ])
  })

  it('should_editRemoveAndAddRows_then_confirmOnlyThePreviewedSets', async () => {
    const onAdd = vi.fn()
    render(<WarmupSheet {...props} onAdd={onAdd} />)
    expect(screen.getByText(/From your first working set/)).toHaveTextContent('80 kg, on the 20 kg bar at Iron Vault.')
    await userEvent.clear(screen.getByLabelText('Warm-up 2 weight'))
    await userEvent.type(screen.getByLabelText('Warm-up 2 weight'), '35')
    await userEvent.click(screen.getByRole('button', { name: 'Remove warm-up 1' }))
    await userEvent.click(screen.getByRole('button', { name: 'Add a warm-up set' }))
    await userEvent.clear(screen.getByLabelText('Warm-up 2 reps'))
    await userEvent.type(screen.getByLabelText('Warm-up 2 reps'), '3')
    await userEvent.click(screen.getByRole('button', { name: 'Add 2 warm-up sets' }))
    expect(onAdd).toHaveBeenCalledWith([{ weightKg: 35, reps: 5 }, { weightKg: 35, reps: 3 }])
  })

  it('should_disableConfirm_when_rowsAreEmptyOrInvalid', async () => {
    render(<WarmupSheet {...props} />)
    await userEvent.clear(screen.getByLabelText('Warm-up 1 weight'))
    expect(screen.getByRole('button', { name: 'Add 2 warm-up sets' })).toBeDisabled()
    await userEvent.click(screen.getByRole('button', { name: 'Remove warm-up 1' }))
    await userEvent.click(screen.getByRole('button', { name: 'Remove warm-up 1' }))
    expect(screen.getByRole('button', { name: 'Add warm-up sets' })).toBeDisabled()
  })

  it('should_cancelWithoutAnEdit_when_dismissed', async () => {
    const onClose = vi.fn()
    const onAdd = vi.fn()
    render(<WarmupSheet {...props} onClose={onClose} onAdd={onAdd} />)
    await userEvent.click(screen.getByRole('button', { name: 'Cancel' }))
    expect(onClose).toHaveBeenCalledOnce()
    expect(onAdd).not.toHaveBeenCalled()
  })
})

it('should_useTheDisplayUnitAndStoreKilograms_when_editingPoundRungs', async () => {
  localStorage.setItem('reprise.units', 'lb')
  const onAdd = vi.fn()
  try {
    render(<WarmupSheet {...props} onAdd={onAdd} />)
    await userEvent.clear(screen.getByLabelText('Warm-up 1 weight'))
    await userEvent.type(screen.getByLabelText('Warm-up 1 weight'), '45')
    await userEvent.click(screen.getByRole('button', { name: 'Add 2 warm-up sets' }))
    expect(onAdd).toHaveBeenCalledWith(expect.arrayContaining([{ weightKg: 20.41, reps: 10 }]))
  } finally { localStorage.removeItem('reprise.units') }
})

it.each(['-1', '10000', '1.234'])('should_refuseInvalidKilogramWeights_when_entered_%s', async weight => {
  render(<WarmupSheet {...props} />)
  await userEvent.clear(screen.getByLabelText('Warm-up 1 weight'))
  await userEvent.type(screen.getByLabelText('Warm-up 1 weight'), weight)
  expect(screen.getByRole('button', { name: 'Add 2 warm-up sets' })).toBeDisabled()
})

it('should_keepTheTierKilograms_when_acceptingAnUntouchedPoundPreview', async () => {
  localStorage.setItem('reprise.units', 'lb')
  const onAdd = vi.fn()
  try {
    render(<WarmupSheet {...props} onAdd={onAdd} />)
    await userEvent.click(screen.getByRole('button', { name: 'Add 2 warm-up sets' }))
    expect(onAdd).toHaveBeenCalledWith(rungs)
  } finally { localStorage.removeItem('reprise.units') }
})
