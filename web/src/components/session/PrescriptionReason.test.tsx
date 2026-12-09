import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { afterEach, it, expect } from 'vitest'
import { setWeightUnit } from '../../theme/preferences'
import PrescriptionReason from './PrescriptionReason'

afterEach(() => localStorage.clear())

it.each([
  ['kg', '12 @ 60 · 10 @ 65 · 8 @ 70 kg'],
  ['lb', '12 @ 132.3 · 10 @ 143.3 · 8 @ 154.3 lb'],
] as const)('should_listPyramidEvidenceInAccountUnits_when_whyExpandsIn_%s', async (unit, expected) => {
  setWeightUnit(unit)
  render(<MemoryRouter><PrescriptionReason placeId={null} result={{ status: 'MATCH', prescription: {
    rule: 'PYRAMID', weightKg: null, setWeightsKg: [62.5, 67.5, 72.5], reps: null, durationSeconds: null,
    reason: { code: 'PYRAMID_UP', fromKg: [60, 65, 70], toKg: [62.5, 67.5, 72.5], reps: [12, 10, 8], date: '2026-10-15', source: { tier: 'DEFAULT', equipment: 'barbell' } },
    evidence: { lastSessionDate: '2026-10-15', countedSets: [[12, 60], [10, 65], [8, 70]].map(([reps, weightKg]) => ({ reps: reps!, weightKg: weightKg!, durationSeconds: null, completed: true })), stepSource: null, missStreak: 0 },
  } }} /></MemoryRouter>)
  await userEvent.click(screen.getByRole('button', { name: 'why' }))
  expect(screen.getByText(expected)).toBeInTheDocument()
})
