import * as z from 'zod/v4'
import { dryRunField, exerciseNameField, id, isoDate, PREVIEW_ID_MESSAGE, previewIdField, requirePreviewId } from './schemas.js'

/** A copy of `com.reprise.symptom.BodyRegion`; the API refuses any other value. */
export const BODY_REGIONS = [
  'HEAD', 'NECK', 'SHOULDER_LEFT', 'SHOULDER_RIGHT', 'UPPER_ARM_LEFT', 'UPPER_ARM_RIGHT', 'ELBOW_LEFT', 'ELBOW_RIGHT',
  'FOREARM_LEFT', 'FOREARM_RIGHT', 'WRIST_HAND_LEFT', 'WRIST_HAND_RIGHT', 'CHEST', 'ABDOMEN', 'UPPER_BACK', 'LOWER_BACK',
  'HIP_LEFT', 'HIP_RIGHT', 'GLUTE_LEFT', 'GLUTE_RIGHT', 'THIGH_LEFT', 'THIGH_RIGHT', 'KNEE_LEFT', 'KNEE_RIGHT',
  'CALF_LEFT', 'CALF_RIGHT', 'ANKLE_FOOT_LEFT', 'ANKLE_FOOT_RIGHT', 'OTHER',
] as const

/** The parsed shape of `log_symptom` (`CreateSymptomEntryRequest` plus `dryRun` and the by-name exercise). */
export interface SymptomLogArgs {
  id?: string | undefined
  dryRun: boolean
  occurredOn: string
  bodyRegion: (typeof BODY_REGIONS)[number]
  severity: number
  description?: string | undefined
  issueId?: string | undefined
  relatedSessionId?: string | undefined
  exerciseId?: string | undefined
  exerciseName?: string | undefined
  customExerciseName?: string | undefined
}

/**
 * The strict input schema for `log_symptom`. Bounds are `SymptomValidation`'s; the future-date rule
 * is the server's alone (it judges today in UTC+14). Without `exercises:read` an exercise is given
 * by id only, so a name is refused before any request rather than ignored.
 */
export function symptomLogSchema(hasExercisesRead: boolean): z.ZodType<SymptomLogArgs, unknown> {
  const schema = z
    .strictObject({
      id: previewIdField('Entry'),
      dryRun: dryRunField(),
      occurredOn: isoDate.describe('The day the symptom occurred, yyyy-MM-dd. The server refuses future dates.'),
      bodyRegion: z.enum(BODY_REGIONS).describe('Where it is felt; OTHER when no region fits.'),
      severity: z.number().int().min(0).max(10).describe('0 (none) to 10 (worst imaginable).'),
      description: z.string().min(1).max(2000).optional().describe('What it feels like, in the user\'s words, up to 2000 characters.'),
      issueId: id.optional().describe('An existing issue this belongs to; list_symptoms shows open issues and their ids.'),
      relatedSessionId: id.optional().describe('The workout session it relates to.'),
      exerciseId: id.optional().describe('The exercise it relates to.'),
      ...(hasExercisesRead ? { exerciseName: exerciseNameField } : {}),
      customExerciseName: z.string().min(1).max(120).optional().describe('A free-text exercise name, when it is not in the catalogue.'),
    })
    .refine(
      (a) => [a.exerciseId, 'exerciseName' in a ? a.exerciseName : undefined, a.customExerciseName].filter((v) => v !== undefined).length <= 1,
      'Give at most one of exerciseId, exerciseName or customExerciseName.',
    )
    .refine(requirePreviewId, PREVIEW_ID_MESSAGE)
  // The `exerciseName` key exists only in the exercises:read variant, which zod cannot express in the type.
  return schema as z.ZodType<SymptomLogArgs, unknown>
}
