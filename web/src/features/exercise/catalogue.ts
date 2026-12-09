import { z } from 'zod'
import type { MirroredRow } from '../../db/schema'
import { asLoggingKind } from '../session/kinds'
import type { LoggingKind } from '../session/types'

/**
 * One mirrored exercise, narrowed. Everything in `features/exercise` and every screen that renders
 * an exercise reads this shape rather than `MirroredRow.data`, which is `Record<string, unknown>`
 * and had to be cast at every field.
 *
 * `id` and `version` come from the row envelope, not from the payload: the envelope is what the
 * mirror maintains, and `version` is the value `If-Match` must carry on an edit or a delete.
 */
export type CatalogueExercise = {
  id: string
  name: string
  force: string | null
  level: string | null
  mechanic: string | null
  equipment: string | null
  category: string | null
  primaryMuscles: string[]
  secondaryMuscles: string[]
  instructions: string[]
  source: string | null
  /** `null` on a catalogue row, the caller's id on their own. BR-05 turns on this field. */
  ownerId: string | null
  /** Default entry kind from `exercises.default_kind`; see specification §3.3. */
  defaultKind: LoggingKind
  /** Attribution for licensed catalogue text; null on public-domain and own exercises (spec §7). */
  licenseCode: string | null
  licenseAuthor: string | null
  sourceUrl: string | null
  /** Relative image names such as `Barbell_Squat/0.jpg`; `[]` on a row that predates the field. */
  imagePaths: string[]
  version: number
}

/**
 * Deliberately NOT `.strict()`. A server that adds a field to `ExerciseDetailResponse` must not
 * make every mirrored row unreadable on clients that predate it.
 *
 * The parsed value is a *read projection*: a new object is built below from the fields named here,
 * and it is never written back to any table. 5b's review found silent data loss where a zod parse
 * stripped unmodelled fields and the stripped object was then persisted — `exercises` is pull-only
 * and has no client writer at all, so no path here can do that, and this note exists so nobody
 * adds one.
 */
const detailSchema = z.object({
  name: z.string().min(1),
  force: z.string().nullish(),
  level: z.string().nullish(),
  mechanic: z.string().nullish(),
  equipment: z.string().nullish(),
  category: z.string().nullish(),
  primaryMuscles: z.array(z.string()).nullish(),
  secondaryMuscles: z.array(z.string()).nullish(),
  instructions: z.array(z.string()).nullish(),
  source: z.string().nullish(),
  ownerId: z.string().nullish(),
  defaultKind: z.string().nullish(),
  licenseCode: z.string().nullish(),
  licenseAuthor: z.string().nullish(),
  sourceUrl: z.string().nullish(),
  imagePaths: z.array(z.string()).nullish(),
})

/** `null` for a row this client cannot read. The caller skips it; nothing throws. */
export function parseExercise(row: MirroredRow): CatalogueExercise | null {
  const result = detailSchema.safeParse(row.data)
  if (!result.success) return null
  const detail = result.data

  return {
    id: row.id,
    name: detail.name,
    force: detail.force ?? null,
    level: detail.level ?? null,
    mechanic: detail.mechanic ?? null,
    equipment: detail.equipment ?? null,
    category: detail.category ?? null,
    primaryMuscles: detail.primaryMuscles ?? [],
    secondaryMuscles: detail.secondaryMuscles ?? [],
    instructions: detail.instructions ?? [],
    source: detail.source ?? null,
    ownerId: detail.ownerId ?? null,
    defaultKind: asLoggingKind(detail.defaultKind),
    licenseCode: detail.licenseCode ?? null,
    licenseAuthor: detail.licenseAuthor ?? null,
    sourceUrl: detail.sourceUrl ?? null,
    imagePaths: detail.imagePaths ?? [],
    version: row.version,
  }
}

export function parseExercises(rows: MirroredRow[]): CatalogueExercise[] {
  return rows.flatMap((row) => {
    const parsed = parseExercise(row)
    return parsed === null ? [] : [parsed]
  })
}
