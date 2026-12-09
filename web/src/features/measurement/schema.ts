import { formatWeight, type WeightUnit } from '../units/units'
import { z } from 'zod'
import {
  MEASUREMENT_FIELDS,
  MEASUREMENT_FIELD_KEYS,
  type MeasurementFieldKey,
} from './fields'

export type MeasurementValues = {
  [K in MeasurementFieldKey]?: number
}

export type MeasurementDraft = MeasurementValues & {
  measuredOn: string
  note?: string
}

export type BodyMeasurement = MeasurementDraft & {
  id: string
  version: number
  updatedAt: string
}

export type MeasurementPage = {
  items: BodyMeasurement[]
  nextCursor?: string
  hasMore: boolean
}

export type MeasurementPoint = {
  date: string
  value: number
}

export type MeasurementSeries = {
  field: MeasurementFieldKey
  unit: string
  points: MeasurementPoint[]
}

const isoDate = z.string().regex(/^\d{4}-\d{2}-\d{2}$/, 'Enter a calendar date')
const optionalResponseNumber = z
  .number()
  .nullish()
  .transform((value) => value ?? undefined)
const optionalResponseText = z
  .string()
  .nullish()
  .transform((value) => value ?? undefined)

const draftNumberShape = (unit: WeightUnit) => Object.fromEntries(
  MEASUREMENT_FIELDS.map((field) => [
    field.key,
    z
      .number()
      .min(field.min, `${field.label} must be at least ${field.key === 'weightKg' ? formatWeight(field.min, unit) : `${field.min} ${field.unit}`}`)
      .max(field.max, `${field.label} must be at most ${field.key === 'weightKg' ? formatWeight(field.max, unit) : `${field.max} ${field.unit}`}`)
      .optional(),
  ]),
) as unknown as Record<MeasurementFieldKey, z.ZodType<number | undefined>>

const responseNumberShape = Object.fromEntries(
  MEASUREMENT_FIELDS.map((field) => [field.key, optionalResponseNumber]),
) as Record<MeasurementFieldKey, typeof optionalResponseNumber>

export function measurementDraftSchema(today: string, unit: WeightUnit = 'kg'): z.ZodType<MeasurementDraft> {
  return z
    .object({
      measuredOn: isoDate.refine((value) => value <= today, 'Date must not be in the future'),
      ...draftNumberShape(unit),
      note: z.string().max(1000, 'Note must be 1000 characters or fewer').optional(),
    })
    .superRefine((draft, context) => {
      if (MEASUREMENT_FIELDS.every(({ key }) => draft[key] === undefined)) {
        context.addIssue({
          code: z.ZodIssueCode.custom,
          path: ['root'],
          message: 'Enter at least one measured value',
        })
      }
    })
}

const measurementSchema = z.object({
  id: z.string().min(1),
  measuredOn: isoDate,
  ...responseNumberShape,
  note: optionalResponseText,
  version: z.number().int().nonnegative(),
  updatedAt: z.string().min(1),
})

const pageSchema = z.object({
  items: z.array(measurementSchema),
  nextCursor: optionalResponseText,
  hasMore: z.boolean(),
})

const seriesSchema = z.object({
  field: z.enum(MEASUREMENT_FIELD_KEYS),
  unit: z.string().min(1),
  points: z.array(z.object({ date: isoDate, value: z.number() })),
})

export function parseMeasurement(body: unknown): BodyMeasurement {
  return measurementSchema.parse(body)
}

export function parseMeasurementPage(body: unknown): MeasurementPage {
  return pageSchema.parse(body)
}

export function parseMeasurementSeries(body: unknown): MeasurementSeries {
  return seriesSchema.parse(body)
}
