import { createRef } from 'react'
import { render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { parseRack } from '../../features/equipment/model'
import { setWeightUnit } from '../../theme/preferences'
import WeightSheet from './WeightSheet'

const sheet = (value: number, rack: ReturnType<typeof parseRack>[number] | null, rackOff = false) => (
  <WeightSheet exerciseName="Bench" setNumber={1} label="Weight" value={value} kind="STRENGTH" bodyweight={false}
    sessionId="s" observed={null} rack={rack} rackOff={rackOff} returnFocus={createRef()} onChange={vi.fn()} onClose={vi.fn()} />
)
const lbRack = () => parseRack([{ kind: 'BARBELL', mode: 'COUNT', unit: 'lb', base: 45, implementCount: 1, plates: [{ size: 45, count: 8 }] }])[0]!
const kgRack = () => parseRack([{ kind: 'BARBELL', mode: 'COUNT', baseKg: 20, implementCount: 1, plates: [{ sizeKg: 20, count: 8 }] }])[0]!

afterEach(() => localStorage.clear())

describe('WeightSheet mixed units', () => {
  it('should_showTheRackFigureOnUseAndCaption_when_kgAccountAndPoundRack', () => {
    render(sheet(83.91, lbRack()))
    expect(screen.getByRole('button', { name: 'Use 83.91 kg · 185 lb' })).toBeInTheDocument()
    expect(screen.getByText('185 lb on this rack.')).toBeInTheDocument()
  })

  it('should_showTheRackFigureOnUseAndCaption_when_poundAccountAndKgRack', () => {
    setWeightUnit('lb')
    render(sheet(100, kgRack()))
    expect(screen.getByRole('button', { name: 'Use 220.5 lb · 100 kg' })).toBeInTheDocument()
    expect(screen.getByText('100 kg on this rack.')).toBeInTheDocument()
  })

  it('should_keepOneFigure_when_unitsMatchOrNoRack', () => {
    render(sheet(60, kgRack()))
    expect(screen.getByRole('button', { name: 'Use 60 kg' })).toBeInTheDocument()
    expect(screen.queryByText(/on this rack/)).not.toBeInTheDocument()
    expect(document.body).not.toHaveTextContent(/on this rack/)
  })

  it('should_keepOneFigure_when_noRackIsDescribed', () => {
    setWeightUnit('lb')
    render(sheet(100, null))
    expect(screen.getByRole('button', { name: 'Use 220.5 lb' })).toBeInTheDocument()
  })
})

describe('WeightSheet with ambiguous racks', () => {
  it('should_offerNoPlateTrayButKeepTypedWeight_when_rackSuggestionsAreOff', () => {
    render(sheet(83.91, null, true))
    expect(screen.queryByText(/Load the bar/)).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Use 83.91 kg' })).toBeInTheDocument()
  })
  it('should_offerThePlateTray_when_noRackIsDescribedAtAll', () => {
    render(sheet(83.91, null))
    expect(screen.getByText(/Load the bar/)).toBeInTheDocument()
  })
})
