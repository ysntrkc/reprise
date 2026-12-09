export const MEASUREMENT_FIELDS = [
  { key: 'weightKg', label: 'Weight', unit: 'kg', step: 0.01, min: 20, max: 500 },
  { key: 'bodyFatPercent', label: 'Body fat', unit: '%', step: 0.1, min: 1, max: 75 },
  { key: 'waistCm', label: 'Waist', unit: 'cm', step: 0.1, min: 10, max: 300 },
  { key: 'chestCm', label: 'Chest', unit: 'cm', step: 0.1, min: 10, max: 300 },
  { key: 'hipCm', label: 'Hip', unit: 'cm', step: 0.1, min: 10, max: 300 },
  { key: 'armCm', label: 'Arm', unit: 'cm', step: 0.1, min: 10, max: 300 },
  { key: 'thighCm', label: 'Thigh', unit: 'cm', step: 0.1, min: 10, max: 300 },
  { key: 'neckCm', label: 'Neck', unit: 'cm', step: 0.1, min: 10, max: 300 },
] as const

export type MeasurementField = (typeof MEASUREMENT_FIELDS)[number]
export type MeasurementFieldKey = MeasurementField['key']

export const MEASUREMENT_FIELD_KEYS = MEASUREMENT_FIELDS.map(
  ({ key }) => key,
) as [MeasurementFieldKey, ...MeasurementFieldKey[]]

export function fieldByKey(key: MeasurementFieldKey): MeasurementField {
  return MEASUREMENT_FIELDS.find((field) => field.key === key) as MeasurementField
}
