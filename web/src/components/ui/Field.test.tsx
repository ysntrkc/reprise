import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import Field from './Field'

describe('Field', () => {
  it('should_associateTheLabelWithTheControl_when_rendered', () => {
    // Given a label and a control rendered through the render prop
    render(
      <Field label="Routine name">
        {({ id, describedBy }) => <input id={id} aria-describedby={describedBy} />}
      </Field>,
    )
    // When queried by that label
    // Then the association holds
    expect(screen.getByLabelText('Routine name')).toBeInTheDocument()
  })

  it('should_announceTheError_when_oneIsGiven', () => {
    // Given a field carrying an error
    render(
      <Field label="Routine name" error="Name is required">
        {({ id, describedBy }) => <input id={id} aria-describedby={describedBy} />}
      </Field>,
    )
    // When the error region and the control are inspected
    // Then the error is an alert and describes the control
    expect(screen.getByRole('alert')).toHaveTextContent('Name is required')
    expect(screen.getByLabelText('Routine name')).toHaveAccessibleDescription(/Name is required/)
  })

  it('should_describeTheControlWithTheHint_when_oneIsGiven', () => {
    // Given a field carrying a hint
    render(
      <Field label="RIR" hint="Reps in reserve — how many you could still have done.">
        {({ id, describedBy }) => <input id={id} aria-describedby={describedBy} />}
      </Field>,
    )
    // When the control is inspected
    // Then the hint is its accessible description
    expect(screen.getByLabelText('RIR')).toHaveAccessibleDescription(/Reps in reserve/)
  })

  it('should_notSetDescribedBy_when_neitherHintNorErrorIsGiven', () => {
    // Given a field with no hint and no error
    render(<Field label="Notes">{({ id, describedBy }) => <input id={id} aria-describedby={describedBy} />}</Field>)
    // When the control is inspected
    // Then there is no aria-describedby attribute at all
    expect(screen.getByLabelText('Notes')).not.toHaveAttribute('aria-describedby')
  })

  it('should_giveEachFieldItsOwnIds_when_severalAreRendered', () => {
    // Given two fields on one screen
    // Two fields on one screen must not share an id, or the second label points at the first input.
    render(
      <>
        <Field label="Weight">{({ id }) => <input id={id} />}</Field>
        <Field label="Reps">{({ id }) => <input id={id} />}</Field>
      </>,
    )
    // When their control ids are compared
    // Then they differ
    expect(screen.getByLabelText('Weight').id).not.toBe(screen.getByLabelText('Reps').id)
  })

  it('should_setTheLabelAsACondensedEyebrow_when_rendered', () => {
    render(<Field label="Routine name">{({ id }) => <input id={id} />}</Field>)
    expect(screen.getByText('Routine name')).toHaveClass(
      'font-condensed', 'uppercase', 'font-semibold', 'tracking-[0.08em]', 'text-ink-dim', 'text-xs',
    )
  })

  it('should_emphasiseTheErrorInWarn_when_oneIsGiven', () => {
    render(<Field label="Name" error="Required">{({ id }) => <input id={id} />}</Field>)
    expect(screen.getByRole('alert')).toHaveClass('font-semibold', 'text-warn')
  })
})
