import type { FieldNamesMarkedBoolean } from 'react-hook-form'
import { fromDisplay, type WeightUnit } from '../units/units'
import { MEASUREMENT_FIELDS } from './fields'
import type { BodyMeasurement, MeasurementDraft } from './schema'

export function draftOf(measurement: BodyMeasurement): MeasurementDraft {
  return {
    measuredOn: measurement.measuredOn,
    ...Object.fromEntries(
      MEASUREMENT_FIELDS.map(({ key }) => [key, measurement[key]]),
    ),
    note: measurement.note,
  }
}

export function typedOverExisting(
  existing: BodyMeasurement,
  typed: MeasurementDraft,
  dirty: FieldNamesMarkedBoolean<MeasurementDraft>,
): MeasurementDraft {
  const merged = draftOf(existing)
  for (const { key } of MEASUREMENT_FIELDS) {
    if (dirty[key]) merged[key] = typed[key]
  }
  if (dirty.measuredOn) merged.measuredOn = typed.measuredOn
  if (dirty.note) merged.note = typed.note
  return merged
}

// A unit change only changes the readout. Only a weight input event replaces the kept kilograms.
export function keptWeightKg(
  keptKg: number | undefined,
  unit: WeightUnit,
  typed?: string,
): number | undefined {
  if (typed === undefined) return keptKg
  return typed.trim() === '' ? undefined : fromDisplay(Number(typed), unit)
}
