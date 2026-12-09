import { z } from 'zod'
import { parseIsoDate } from './dates'

export const METRIC_TYPES = ['EST_ONE_REP_MAX', 'TOP_SET_WEIGHT', 'TOTAL_VOLUME', 'DURATION', 'DISTANCE'] as const
export type MetricType = (typeof METRIC_TYPES)[number]

/** A different enum from the metrics on purpose — sub-project 9 §7: two axes, not one spelled twice. */
export const RECORD_TYPES = ['EST_1RM', 'MAX_WEIGHT', 'MAX_VOLUME', 'MAX_DURATION', 'MAX_DISTANCE', 'MAX_REPS'] as const
export type RecordType = (typeof RECORD_TYPES)[number]

export type ProgressionPoint = {
  date: string
  value: number
  sessionId: string
  changePercent: number | null
}

export type Trend = { direction: 'UP' | 'DOWN' | 'FLAT'; totalChange: number; totalChangePercent: number | null }

export type Progression = {
  exerciseId: string
  exerciseName: string
  metric: MetricType
  unit: string
  points: ProgressionPoint[]
  trend: Trend | null
}

export type ProducingSet = {
  reps: number | null
  weightKg: number | null
  perSide: boolean
  durationSeconds: number | null
  distanceKm: number | null
}

export type PersonalRecord = {
  exerciseId: string
  exerciseName: string
  recordType: RecordType
  value: number
  unit: string
  achievedOn: string
  sessionId: string
  producingSet: ProducingSet | null
}

/** A response this bundle cannot read. The screen shows an error, never a partial chart (spec §6). */
export class StatsSchemaError extends Error {
  constructor(what: string, cause: z.ZodError) {
    super(`Unreadable ${what} response: ${cause.issues.map((issue) => `${issue.path.join('.')} ${issue.message}`).join('; ')}`)
    this.name = 'StatsSchemaError'
  }
}

const text = z.string().min(1)
const isoDate = z.string().refine((value) => parseIsoDate(value) !== null, 'is not a calendar date')

/**
 * Every generated analytics field is optional, and a documented `null` can arrive as `null` or be
 * absent — the undefined-versus-null hazard the sync mirror already paid for. Both become `null`.
 */
const orNull = <T extends z.ZodTypeAny>(schema: T) =>
  schema.nullish().transform((value): z.output<T> | null => value ?? null)

const pointSchema = z.object({
  date: isoDate,
  value: z.number(),
  sessionId: text,
  changePercent: orNull(z.number()),
})

const trendSchema = z.object({
  // The generated type says `string`; the contract says three values, and the screen branches on them.
  direction: z.enum(['UP', 'DOWN', 'FLAT']),
  totalChange: z.number(),
  totalChangePercent: orNull(z.number()),
})

const progressionSchema = z.object({
  exerciseId: text,
  exerciseName: text,
  metric: z.enum(METRIC_TYPES),
  unit: text,
  points: z
    .array(pointSchema)
    .nullish()
    .transform((points) => points ?? []),
  trend: orNull(trendSchema),
})

const producingSetSchema = z.object({
  reps: orNull(z.number()),
  weightKg: orNull(z.number()),
  perSide: z
    .boolean()
    .nullish()
    .transform((perSide) => perSide === true),
  durationSeconds: orNull(z.number()),
  distanceKm: orNull(z.number()),
})

const recordSchema = z.object({
  exerciseId: text,
  exerciseName: text,
  recordType: z.enum(RECORD_TYPES),
  value: z.number(),
  unit: text,
  achievedOn: isoDate,
  sessionId: text,
  producingSet: orNull(producingSetSchema),
})

const recordsSchema = z.object({
  items: z
    .array(recordSchema)
    .nullish()
    .transform((items) => items ?? []),
})

export function parseProgression(body: unknown): Progression {
  const result = progressionSchema.safeParse(body)
  if (!result.success) throw new StatsSchemaError('progression', result.error)
  return result.data
}

export function parseRecords(body: unknown): PersonalRecord[] {
  const result = recordsSchema.safeParse(body)
  if (!result.success) throw new StatsSchemaError('personal-records', result.error)
  return result.data.items
}
