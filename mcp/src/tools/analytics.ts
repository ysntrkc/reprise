import type { McpServer } from '@modelcontextprotocol/server'
import * as z from 'zod/v4'
import type { components } from '../api/types.js'
import type { RepriseClient } from '../client/RepriseClient.js'
import { toolError } from '../client/errors.js'
import { formatPersonalRecords, formatProgression, formatTrainingSummary } from '../format/analytics.js'
import { resolveExerciseName } from './resolve.js'
import { dateRangeFields, daysBefore, EXACTLY_ONE_EXERCISE, exactlyOneExercise, id, utcToday } from './schemas.js'
import { textResult } from './results.js'
import { READ_TOOL } from './annotations.js'

type Schemas = components['schemas']

const SCOPE = 'analytics:read'
const EXERCISES_SCOPE = 'exercises:read'

const metric = z
  .enum(['TOP_SET_WEIGHT', 'EST_ONE_REP_MAX', 'TOTAL_VOLUME', 'DURATION', 'DISTANCE'])
  .describe('Which progression measure to chart. The unit of the values comes from the server.')

const exerciseNameField = z.string().min(1).max(100).describe('Exercise name to look up; use exerciseId instead when you have it.')

const idOnlyInput = z.strictObject({ exerciseId: id.describe('The exercise to chart.'), metric, ...dateRangeFields })

const idOrNameInput = z
  .strictObject({
    exerciseId: id.optional().describe('The exercise to chart. Give exactly one of exerciseId or exerciseName.'),
    exerciseName: exerciseNameField.optional(),
    metric,
    ...dateRangeFields,
  })
  .refine(exactlyOneExercise, EXACTLY_ONE_EXERCISE)

type ProgressionArgs = { exerciseId?: string; exerciseName?: string; metric: string; from?: string; to?: string }

export function resolveSummaryRange(today: string, from?: string, to?: string): { from: string; to: string; defaulted: boolean } {
  const end = to ?? today
  const start = from ?? daysBefore(end, 27)
  return { from: start, to: end, defaulted: from === undefined || to === undefined }
}

export function registerAnalyticsTools(
  server: McpServer,
  client: RepriseClient,
  hasExercisesRead: boolean,
  today: () => string = utcToday,
): void {
  const handler = async (args: ProgressionArgs) => {
    let exerciseId = args.exerciseId
    if (exerciseId == null && args.exerciseName != null) {
      try {
        const resolved = await resolveExerciseName(client, args.exerciseName)
        if (resolved.kind === 'choose') return textResult(resolved.text)
        exerciseId = resolved.id
      } catch (err) {
        return toolError(err, EXERCISES_SCOPE)
      }
    }
    try {
      const response = await client.get<Schemas['ProgressionResponse']>('/analytics/progression', {
        exerciseId,
        metric: args.metric,
        from: args.from,
        to: args.to,
      })
      return textResult(formatProgression(response))
    } catch (err) {
      return toolError(err, SCOPE)
    }
  }

  const description =
    'Returns how one exercise progressed over time for a chosen metric, with the trend. Values and units come from the server.'
  if (hasExercisesRead) {
    server.registerTool('get_progression', { title: 'Get progression', annotations: READ_TOOL, description, inputSchema: idOrNameInput }, handler)
  } else {
    server.registerTool('get_progression', { title: 'Get progression', annotations: READ_TOOL, description, inputSchema: idOnlyInput }, handler)
  }

  server.registerTool(
    'get_training_summary',
    {
      title: 'Get training summary',
      annotations: READ_TOOL,
      description: 'Summarises completed sessions, weekly consistency, hard sets per muscle and top exercises. ' +
        'Defaults to 28 UTC calendar days ending today; pass from/to for a local period. Values come from the server.',
      inputSchema: z.strictObject({ ...dateRangeFields }),
    },
    async (args) => {
      const range = resolveSummaryRange(today(), args.from, args.to)
      try {
        const response = await client.get<Schemas['TrainingSummaryResponse']>('/analytics/summary', {
          from: range.from,
          to: range.to,
        })
        return textResult(formatTrainingSummary(response, range.defaulted))
      } catch (err) {
        const result = toolError(err, SCOPE)
        if (!range.defaulted) return result
        const note = `Range sent: from ${range.from} to ${range.to} (missing dates were filled in using UTC today and a 28-day window).`
        const [first, ...rest] = result.content
        return first?.type === 'text' ? { ...result, content: [{ ...first, text: `${first.text}\n${note}` }, ...rest] } : result
      }
    },
  )

  server.registerTool(
    'get_personal_records',
    {
      title: 'Get personal records',
      annotations: READ_TOOL,
      description: 'Returns the user\'s personal records, optionally for one exercise. Values and units come from the server.',
      inputSchema: z.strictObject({ exerciseId: id.optional().describe('Limit the records to this exercise.') }),
    },
    async (args) => {
      try {
        const response = await client.get<Schemas['PersonalRecordsResponse']>('/analytics/personal-records', args)
        return textResult(formatPersonalRecords(response))
      } catch (err) {
        return toolError(err, SCOPE)
      }
    },
  )
}
