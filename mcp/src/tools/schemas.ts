import * as z from 'zod/v4'

/** Shared input schemas for the read and write tools; each mirrors a constraint the REST API enforces. */

function isRealDate(value: string): boolean {
  const [y, m, d] = value.split('-').map(Number)
  const date = new Date(Date.UTC(y ?? 0, (m ?? 1) - 1, d ?? 1))
  return date.getUTCFullYear() === y && date.getUTCMonth() === (m ?? 1) - 1 && date.getUTCDate() === d
}

export const isoDate = z
  .string()
  .regex(/^\d{4}-\d{2}-\d{2}$/, 'Use an ISO date, yyyy-MM-dd')
  .refine(isRealDate, 'Not a real calendar date')

export const id = z.uuid()

export const cursor = z.string().min(1).describe('The nextCursor value from a previous page, to fetch the next page.')

export const limit = z.number().int().min(1).max(50).describe('Page size, 1 to 50.')

export const pagingFields = { cursor: cursor.optional(), limit: limit.optional() }

export const dateRangeFields = {
  from: isoDate.optional().describe('Earliest date, inclusive, yyyy-MM-dd.'),
  to: isoDate.optional().describe('Latest date, inclusive, yyyy-MM-dd.'),
}

const DAY_MS = 86_400_000

/** Today's calendar date in UTC, yyyy-MM-dd. */
export const utcToday = (): string => new Date().toISOString().slice(0, 10)

/** The UTC calendar date `days` before `isoDay` (both yyyy-MM-dd). */
export function daysBefore(isoDay: string, days: number): string {
  return new Date(Date.parse(`${isoDay}T00:00:00Z`) - days * DAY_MS).toISOString().slice(0, 10)
}

/** Every write tool previews unless told otherwise; the wording names what the preview holds back. */
export const dryRunField = (previews = 'without saving', confirms = 'save') =>
  z.boolean().default(true).describe(`True (the default) previews ${previews}. Set false to ${confirms}.`)

/** The id a create tool generates at preview, so the confirm names the same row. */
export const previewIdField = (record: string) =>
  id.optional().describe(`${record} id. Use the id from a preview when confirming; omit it to have one generated.`)

export const PREVIEW_ID_MESSAGE = 'To save, pass the id from the preview (dryRun: false needs id).'

export const requirePreviewId = (a: { dryRun: boolean; id?: string | undefined }): boolean => a.dryRun || a.id !== undefined

export const exerciseNameField = z.string().min(1).max(100).optional().describe('Exercise name to look up; use exerciseId when you have it.')

export const placeNameField = z.string().min(1).max(100).optional().describe('Place name to look up; use placeId when you have it.')

export const EXACTLY_ONE_EXERCISE = 'Give exactly one of exerciseId or exerciseName.'

export const exactlyOneExercise = (e: { exerciseId?: unknown; exerciseName?: unknown }): boolean => (e.exerciseId == null) !== (e.exerciseName == null)
