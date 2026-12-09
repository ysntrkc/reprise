import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import NumericField, { parseValue } from './NumericField'
import { TOUCH_MIN_CLASS } from './touch'

describe('NumericField', () => {
  it('should_showTheValue_when_oneIsSet', () => {
    // Given a numeric value
    render(<NumericField label="Weight" value={82.5} onValueChange={vi.fn()} />)
    // When the box is inspected
    // Then it shows that value
    expect(screen.getByLabelText('Weight')).toHaveValue(82.5)
  })

  it('should_showAnEmptyBox_when_valueIsNull', () => {
    // Given a null value
    render(<NumericField label="Weight" value={null} onValueChange={vi.fn()} />)
    // When the box is inspected
    // Then it is empty, not a zero
    expect(screen.getByLabelText('Weight')).toHaveValue(null)
  })

  it('should_reportZero_when_zeroIsTyped', async () => {
    // Given an empty RIR field
    // Zero is a real datum: `rir: 0` is a set taken to failure.
    const onValueChange = vi.fn()
    render(<NumericField label="RIR" value={null} onValueChange={onValueChange} />)
    // When a zero is typed
    await userEvent.type(screen.getByLabelText('RIR'), '0')
    // Then zero is reported, not null
    expect(onValueChange).toHaveBeenLastCalledWith(0)
  })

  it('should_reportNull_when_theBoxIsCleared', async () => {
    // Given a field holding a value
    const onValueChange = vi.fn()
    render(<NumericField label="RIR" value={3} onValueChange={onValueChange} />)
    // When it is cleared
    await userEvent.clear(screen.getByLabelText('RIR'))
    // Then the value is ABSENT, not zero. A cleared box reporting 0 would record the hardest
    // possible set — the single most damaging confusion this primitive can make.
    expect(onValueChange).toHaveBeenLastCalledWith(null)
  })

  it('should_reportNull_when_theInputIsNotANumber', async () => {
    // Given an empty field
    const onValueChange = vi.fn()
    render(<NumericField label="Weight" value={null} onValueChange={onValueChange} />)
    // When a transiently unparseable value such as a lone '-' is typed
    // A number input can hold a transiently unparseable value such as a lone '-'.
    await userEvent.type(screen.getByLabelText('Weight'), '-')
    // Then null is reported
    expect(onValueChange).toHaveBeenLastCalledWith(null)
  })

  it('should_beANumericKeypad_when_focusedOnAPhone', () => {
    // Given a numeric field
    render(<NumericField label="Weight" value={null} onValueChange={vi.fn()} />)
    // When its input attributes are inspected
    const input = screen.getByLabelText('Weight')
    // Then it is a number input with a decimal inputmode
    expect(input).toHaveAttribute('type', 'number')
    expect(input).toHaveAttribute('inputmode', 'decimal')
  })

  it('should_meetTheTouchFloor_when_rendered', () => {
    // Given a numeric field
    render(<NumericField label="Weight" value={null} onValueChange={vi.fn()} />)
    // When its classes are inspected
    // Then it carries the touch-floor class
    expect(screen.getByLabelText('Weight')).toHaveClass(TOUCH_MIN_CLASS)
  })

  it('should_setTheFiguresInTheCondensedTabularWidth_when_rendered', () => {
    // Given a numeric field
    // Figures get the condensed width so a column of loads holds one vertical track (spec §2.5).
    render(<NumericField label="Weight" value={null} onValueChange={vi.fn()} />)
    // When its classes are inspected
    const input = screen.getByLabelText('Weight')
    // Then it is set condensed and tabular
    expect(input).toHaveClass('font-condensed')
    expect(input).toHaveClass('tabular-nums')
  })

  it('should_announceTheError_when_oneIsGiven', () => {
    // Given a numeric field carrying an error
    render(<NumericField label="Weight" value={null} onValueChange={vi.fn()} error="Too heavy" />)
    // When the alert region is inspected
    // Then the error text is announced
    expect(screen.getByRole('alert')).toHaveTextContent('Too heavy')
  })

  it('should_showTheUnitInsideTheBox_when_unitIsGiven', () => {
    render(<NumericField label="Weight" unit="kg" value={null} onValueChange={vi.fn()} />)
    expect(screen.getByText('kg')).toBeInTheDocument()
    expect(screen.getByLabelText('Weight')).toHaveClass('text-xl', 'border-line-strong')
  })
})

describe('parseValue', () => {
  it.each([
    ['82,5', 82.5], ['0,5', 0.5], ['-2,5', -2.5], ['82.5', 82.5],
    ['', null], ['  ', null], ['0', 0], ['garbage', null], ['1,2,3', null],
    ['1.2,3', null], ['Infinity', null],
  ])('should_parseOrRejectTheInput_when_rawIs%s', (raw, expected) => {
    expect(parseValue(raw)).toBe(expected)
  })
})
