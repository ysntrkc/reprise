import { z } from 'zod'
import { todayIn, toIsoDate } from '../stats/dates'
import type { components } from '../../api/types'
import { BODY_REGIONS } from './regions'

type Schemas = components['schemas']

export type SymptomEntryRow = Schemas['SymptomEntryPayload'] & {
  id: string
  occurredOn: string
  bodyRegion: string
  severity: number
  version: number
  updatedAt: string
}

export type SymptomIssueRow = Schemas['SymptomIssuePayload'] & {
  id: string
  title: string
  openedOn: string
  version: number
  updatedAt: string
}

const calendarDate = z.string().regex(/^\d{4}-\d{2}-\d{2}$/).refine((value) => {
  const parsed = new Date(`${value}T00:00:00Z`)
  return !Number.isNaN(parsed.valueOf()) && parsed.toISOString().slice(0, 10) === value
}, 'Enter a calendar date')

const identity = {
  id: z.string().uuid().optional(),
  version: z.number().int().nonnegative().optional(),
}

const optionalId = z.string().uuid().nullish()
const optionalRegion = z.enum(BODY_REGIONS).nullish()

export const symptomEntryInput = z.object({
  ...identity,
  // The device's LOCAL date, never `toISOString()` (a UTC date): at 01:00 in UTC+3 the UTC date
  // is still yesterday, and the form would refuse the user's own today.
  occurredOn: calendarDate.refine(
    (value) => value <= toIsoDate(todayIn(new Date())),
    'Date must not be in the future',
  ),
  bodyRegion: z.enum(BODY_REGIONS),
  severity: z.number().int().min(0).max(10),
  description: z.string().max(2000).nullish(),
  relatedSessionId: optionalId,
  relatedExerciseId: optionalId,
  customExerciseName: z.string().max(120).nullish(),
  issueId: optionalId,
}).superRefine((value, context) => {
  if (value.relatedExerciseId != null && value.customExerciseName != null) {
    context.addIssue({
      code: 'custom',
      path: ['customExerciseName'],
      message: 'Choose an exercise or enter its name',
    })
  }
  if ((value.id == null) !== (value.version == null)) {
    context.addIssue({
      code: 'custom',
      path: ['version'],
      message: 'An edit needs its id and version',
    })
  }
})

export const symptomIssueInput = z.object({
  ...identity,
  title: z
    .string()
    .max(80)
    .refine((value) => value.trim().length > 0, 'A title is required'),
  bodyRegion: optionalRegion,
  openedOn: calendarDate,
  resolvedOn: calendarDate.nullish(),
}).superRefine((value, context) => {
  if (value.resolvedOn != null && value.resolvedOn < value.openedOn) {
    context.addIssue({
      code: 'custom',
      path: ['resolvedOn'],
      message: 'Resolution cannot precede opening',
    })
  }
  if ((value.id == null) !== (value.version == null)) {
    context.addIssue({
      code: 'custom',
      path: ['version'],
      message: 'An edit needs its id and version',
    })
  }
})

export type SymptomEntryInput = z.input<typeof symptomEntryInput>
export type SymptomIssueInput = z.input<typeof symptomIssueInput>
