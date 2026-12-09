import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import { setWeightUnit } from '../../theme/preferences'
import MeasurementList from './MeasurementList'
import type { BodyMeasurement } from './schema'

const ROW: BodyMeasurement = {
  id: '0199a1b2-c3d4-7000-8000-000000000001',
  measuredOn: '2026-09-22',
  weightKg: 80.5,
  waistCm: 90,
  note: 'Morning',
  version: 1,
  updatedAt: '2026-09-22T08:00:00Z',
}

describe('MeasurementList', () => {
  it('should_renderOnlyPresentValues_when_aMeasurementHasNullableFields', () => {
    // Given/When
    render(
      <MeasurementList
        items={[ROW]}
        onEdit={vi.fn()}
      />,
    )

    // Then
    expect(screen.getByText('Weight 80.5 kg · Waist 90 cm')).toBeInTheDocument()
    expect(screen.queryByText(/Body fat/)).not.toBeInTheDocument()
    expect(screen.getByText('Morning')).toBeInTheDocument()
  })

  it('should_nameEachCircumference_when_severalShareAUnit', () => {
    // Given: six values in cm, which a bare "81.1 cm · 92.2 cm · …" would leave unidentifiable
    const row: BodyMeasurement = {
      ...ROW,
      weightKg: undefined,
      waistCm: 81.1,
      chestCm: 92.2,
      hipCm: 94.3,
      armCm: 31.4,
      thighCm: 52.5,
      neckCm: 34.6,
    }

    // When
    render(<MeasurementList items={[row]} onEdit={vi.fn()} />)

    // Then: in the fields' own order, each value under its own label
    expect(
      screen.getByText(
        'Waist 81.1 cm · Chest 92.2 cm · Hip 94.3 cm · Arm 31.4 cm · Thigh 52.5 cm · Neck 34.6 cm',
      ),
    ).toBeInTheDocument()
  })

  it('should_passTheSelectedRowAndTrigger_when_theRowIsPressed', async () => {
    // Given
    const user = userEvent.setup()
    const onEdit = vi.fn()
    render(<MeasurementList items={[ROW]} onEdit={onEdit} />)

    // When
    const trigger = screen.getByRole('button', { name: /Edit measurement from/ })
    await user.click(trigger)

    // Then
    expect(onEdit).toHaveBeenCalledWith(ROW, trigger)
    expect(screen.queryByRole('button', { name: 'Delete' })).not.toBeInTheDocument()
  })
})

it.each([['kg', '1,234.5'], ['lb', '2,721.6']] as const)('should_formatBodyWeightFigures_when_unitIs%s', (unit, figure) => {
  // Given a value large enough to require the house number grouping.
  setWeightUnit(unit)
  // When shown in either unit.
  render(<MeasurementList items={[{ ...ROW, weightKg: 1234.5 }]} onEdit={vi.fn()} />)
  // Then body weight uses the same number format as other measurements.
  expect(screen.getByText(`Weight ${figure} ${unit} · Waist 90 cm`)).toBeInTheDocument()
  setWeightUnit('kg')
})

it('should_describeTheValuesAndNote_when_aMeasurementRowIsFocused', () => {
  render(<MeasurementList items={[ROW]} onEdit={vi.fn()} />)
  expect(screen.getByRole('button', { name: /Edit measurement from/ })).toHaveAccessibleDescription('Weight 80.5 kg · Waist 90 cm Morning')
})
