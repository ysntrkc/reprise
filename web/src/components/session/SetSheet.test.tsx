import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createRef } from 'react'
import { describe, expect, it, vi } from 'vitest'
import type { SetDraft } from '../../features/session/types'
import SetSheet from './SetSheet'

const set = (patch: Partial<SetDraft> = {}): SetDraft => ({
  id: 's1', setIndex: 1, setType: 'WORKING', reps: 5, repsLabel: null, weightKg: 80,
  perSide: false, durationSeconds: null, distanceKm: null, rpm: null, rir: null, rpe: null,
  restSeconds: null, completed: false, note: null, ...patch,
})
const renderSheet = (patch: Partial<SetDraft> = {}, onChange = vi.fn(), onClose = vi.fn()) => {
  render(<SetSheet set={set(patch)} caption="Squat · 80 kg × 5 · not logged yet" returnFocus={createRef()} onChange={onChange} onClose={onClose} />)
  return { onChange, onClose }
}

describe('SetSheet', () => {
  it('should_offerTheFourTypesWithWhatEachChanges_when_opened', () => {
    renderSheet({ setType: 'DROP' })

    expect(screen.getByRole('dialog', { name: 'Set 2' })).toBeInTheDocument()
    expect(screen.getByText('Squat · 80 kg × 5 · not logged yet')).toBeInTheDocument()
    expect(screen.getAllByRole('radio').map((radio) => (radio as HTMLInputElement).checked)).toEqual([false, false, true, false])
    expect(screen.getByRole('radio', { name: /Working/ })).toBeInTheDocument()
    expect(screen.getByRole('radio', { name: /Warm-up/ })).toBeInTheDocument()
    expect(screen.getByRole('radio', { name: /Drop set/ })).toBeInTheDocument()
    expect(screen.getByRole('radio', { name: /To failure/ })).toBeInTheDocument()
    expect(screen.getByText('Left out of records, progression and muscle balance.')).toBeInTheDocument()
  })

  it('should_writeOnlyTheType_when_aTypeIsChosen', async () => {
    const { onChange } = renderSheet()

    await userEvent.click(screen.getByRole('radio', { name: /Warm-up/ }))

    expect(onChange).toHaveBeenCalledExactlyOnceWith({ setType: 'WARMUP' })
  })

  it('should_limitTheNoteTo255Characters_when_longTextIsPasted', async () => {
    const { onChange } = renderSheet()
    const field = screen.getByLabelText('Note for this set')
    expect(field).toHaveAttribute('maxlength', '255')

    await userEvent.click(field)
    await userEvent.paste('x'.repeat(300))

    expect(onChange).toHaveBeenLastCalledWith({ note: 'x'.repeat(255) })
  })

  it('should_storeAnEmptyNoteAsNull_when_theTextIsCleared', async () => {
    const { onChange } = renderSheet({ note: 'belt on' })
    const field = screen.getByLabelText('Note for this set')
    expect(field).toHaveValue('belt on')

    await userEvent.clear(field)

    expect(onChange).toHaveBeenLastCalledWith({ note: null })
  })

  it('should_closeWithoutWriting_when_doneIsPressed', async () => {
    const { onChange, onClose } = renderSheet()

    await userEvent.click(screen.getByRole('button', { name: 'Done' }))

    expect(onClose).toHaveBeenCalledOnce()
    expect(onChange).not.toHaveBeenCalled()
  })
})
