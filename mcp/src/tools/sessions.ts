import type { McpServer } from '@modelcontextprotocol/server'
import * as z from 'zod/v4'
import type { components } from '../api/types.js'
import type { RepriseClient } from '../client/RepriseClient.js'
import { toolError } from '../client/errors.js'
import { formatLastValues, formatSession, formatSessionPage } from '../format/sessions.js'
import { dateRangeFields, id, pagingFields } from './schemas.js'
import { resolvePlaceName } from './resolve.js'
import { textResult } from './results.js'
import { READ_TOOL } from './annotations.js'

type Schemas = components['schemas']

const SCOPE = 'sessions:read'

const exerciseIds = z
  .array(z.uuid())
  .min(1)
  .max(200)
  // The server parses UUIDs case-insensitively and answers in lowercase, so distinctness and the
  // later match against its items are both judged on the lowercase form.
  .refine((ids) => new Set(ids.map((i) => i.toLowerCase())).size === ids.length, 'exerciseIds must be distinct')
  .describe('One to 200 distinct exercise ids.')

export function registerSessionTools(server: McpServer, client: RepriseClient, hasPlacesRead = false): void {
  server.registerTool(
    'list_workout_sessions',
    {
      title: 'List workout sessions',
      annotations: READ_TOOL,
      description:
        "Lists the user's workout sessions, newest first, optionally within a date range, by status or by place. Returns one page; pass nextCursor as cursor, with the same filters, to continue.",
      // Strict, so a `place` sent without places:read is refused rather than stripped, which would
      // silently return the unfiltered history.
      inputSchema: z
        .strictObject({
          ...dateRangeFields,
          status: z.enum(['DRAFT', 'COMPLETED']).optional(),
          placeId: id.optional().describe('Only sessions at this place.'),
          ...(hasPlacesRead
            ? { place: z.string().min(1).max(100).optional().describe('Only sessions at the place with this name; use placeId when you have it.') }
            : {}),
          ...pagingFields,
        })
        .refine((a) => (a as { placeId?: unknown }).placeId == null || (a as { place?: unknown }).place == null, 'Give at most one of placeId or place.'),
    },
    async (args) => {
      const { place, ...query } = args as typeof args & { place?: string }
      let heading: string | undefined
      if (place != null) {
        try {
          const found = await resolvePlaceName(client, place)
          if (found.kind === 'choose') return textResult(found.text)
          query.placeId = found.id
          heading = `Sessions at ${found.name}`
        } catch (err) {
          return toolError(err, 'places:read')
        }
      }
      try {
        const page = await client.get<Schemas['CursorPageWorkoutSessionSummary']>('/workout-sessions', query)
        const text = formatSessionPage(page)
        return textResult(heading == null ? text : `${heading}\n${text}`)
      } catch (err) {
        return toolError(err, SCOPE)
      }
    },
  )

  server.registerTool(
    'get_workout_session',
    {
      title: 'Get workout session',
      annotations: READ_TOOL,
      description: 'Returns one workout session with its exercises and every set, by session id.',
      inputSchema: z.object({ id }),
    },
    async (args) => {
      try {
        const session = await client.get<Schemas['WorkoutSessionResponse']>(`/workout-sessions/${encodeURIComponent(args.id)}`)
        return textResult(formatSession(session))
      } catch (err) {
        return toolError(err, SCOPE)
      }
    },
  )

  server.registerTool(
    'get_last_values',
    {
      title: 'Get last values',
      annotations: READ_TOOL,
      description:
        'Returns, for each requested exercise, the sets from its most recent completed session. Use it to see what weight and reps the user last did.',
      inputSchema: z.object({ exerciseIds }),
    },
    async (args) => {
      try {
        const ids = args.exerciseIds.map((i) => i.toLowerCase())
        const response = await client.get<Schemas['LastValuesResponse']>('/workout-sessions/last-values', {
          exerciseIds: ids.join(','),
        })
        return textResult(formatLastValues(response, ids))
      } catch (err) {
        return toolError(err, SCOPE)
      }
    },
  )
}
