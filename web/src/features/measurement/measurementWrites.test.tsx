import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import type { FieldNamesMarkedBoolean } from 'react-hook-form'
import type { ApiClient } from '../../api/client'
import { setWeightUnit } from '../../theme/preferences'
import type { WeightUnit } from '../units/units'
import { keptWeightKg, typedOverExisting } from './draft'
import MeasurementForm from './MeasurementForm'
import { measurementDraftSchema, type BodyMeasurement, type MeasurementDraft } from './schema'

type Cases = {
  measurementFields: { name: string; unit: WeightUnit; expected: unknown }[]
  measurementDraftSchema: {
    name: string; today: string; unit: WeightUnit; draft: MeasurementDraft; expected: unknown
  }[]
  measurementDraftFromControls: {
    name: string; today: string; unit: WeightUnit
    controls: { measuredOn: string; values: Record<string, string>; note: string }
    expected: MeasurementDraft
  }[]
  typedOverExisting: {
    name: string; existing: BodyMeasurement; typed: MeasurementDraft
    dirty: FieldNamesMarkedBoolean<MeasurementDraft>; expected: MeasurementDraft
  }[]
  keptWeightKg: { name: string; unit: WeightUnit; keptKg?: number; typed?: string; expected: number | null }[]
}

describe('contract/measurement-writes.json', () => {
  const cases = JSON.parse(readFileSync(
    join(import.meta.dirname, '../../../../contract/measurement-writes.json'), 'utf8',
  )) as Cases

  it.each(cases.measurementFields)('measurementFields: $name', ({ unit, expected }) => {
    // Given
    setWeightUnit(unit)
    const client = new QueryClient()
    render(<QueryClientProvider client={client}><MeasurementForm /></QueryClientProvider>)

    // When
    const fields = screen.getAllByRole<HTMLInputElement>('spinbutton').map((input) => {
      const label = input.labels?.[0]?.textContent ?? ''
      const [, name, displayUnit] = /^(.*) \((.*)\)$/.exec(label) ?? []
      return {
        key: input.name, label: name, unit: displayUnit,
        step: Number(input.step), min: Number(input.min), max: Number(input.max),
      }
    })

    // Then
    expect(fields).toEqual(expected)
  })

  it.each(cases.measurementDraftSchema)('measurementDraftSchema: $name', ({ draft, today, unit, expected }) => {
    // When
    const result = measurementDraftSchema(today, unit).safeParse(draft)

    // Then
    expect(result.success ? { draft: result.data } : {
      errors: Object.fromEntries(result.error.issues.map(({ path, message }) => [String(path[0]), message] as const)),
    }).toStrictEqual(expected)
  })

  it.each(cases.measurementDraftFromControls)('measurementDraftFromControls: $name', async ({ controls, today, unit, expected }) => {
    // Given
    setWeightUnit(unit)
    vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(true)
    const client = new QueryClient()
    const request = vi.fn<ApiClient['request']>().mockResolvedValue({
      ...expected, id: 'measurement', version: 0, updatedAt: '2026-09-22T08:00:00Z',
    })
    render(<QueryClientProvider client={client}>
      <MeasurementForm today={today} apiClient={{ request, download: vi.fn() } as never} />
    </QueryClientProvider>)

    // When
    fireEvent.change(screen.getByLabelText('Date'), { target: { value: controls.measuredOn } })
    for (const input of screen.getAllByRole<HTMLInputElement>('spinbutton')) {
      if (Object.hasOwn(controls.values, input.name)) {
        fireEvent.input(input, { target: { value: controls.values[input.name] } })
      }
    }
    fireEvent.change(screen.getByLabelText('Note'), { target: { value: controls.note } })
    fireEvent.submit(screen.getByLabelText('Date').closest('form')!)

    // Then
    await waitFor(() => expect(request).toHaveBeenCalledOnce())
    const body = request.mock.calls[0]![1]?.body
    expect(typeof body).toBe('string')
    const { id, ...draft } = JSON.parse(body as string) as MeasurementDraft & { id: string }
    expect(typeof id).toBe('string')
    expect(draft).toStrictEqual(expected)
  })

  it.each(cases.typedOverExisting)('typedOverExisting: $name', ({ existing, typed, dirty, expected }) => {
    // When / Then
    expect(typedOverExisting(existing, typed, dirty)).toEqual(expected)
  })

  it.each(cases.keptWeightKg)('keptWeightKg: $name', ({ keptKg, typed, unit, expected }) => {
    // When / Then
    expect(keptWeightKg(keptKg, unit, typed)).toBe(expected ?? undefined)
  })
})
