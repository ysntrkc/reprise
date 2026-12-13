import type { McpServer } from '@modelcontextprotocol/server'
import * as z from 'zod/v4'
import type { components } from '../api/types.js'
import type { RepriseClient } from '../client/RepriseClient.js'
import { toolError } from '../client/errors.js'
import { formatExercise, formatExercisePage } from '../format/exercises.js'
import { id, pagingFields } from './schemas.js'
import { textResult } from './results.js'
import { READ_TOOL } from './annotations.js'

type Schemas = components['schemas']

const SCOPE = 'exercises:read'

const optionalText = z.string().min(1).optional()

export function registerExerciseTools(server: McpServer, client: RepriseClient): void {
  server.registerTool(
    'search_exercises',
    {
      title: 'Search exercises',
      annotations: READ_TOOL,
      description:
        'Searches the exercise catalogue and the user\'s own exercises by name, equipment, muscle, category or level. Returns one page; pass nextCursor as cursor to continue.',
      inputSchema: z.object({
        q: z.string().min(1).max(100).optional().describe('Text to match against exercise names.'),
        equipment: optionalText,
        muscle: optionalText,
        category: optionalText,
        level: optionalText,
        ownedOnly: z.boolean().optional().describe('Only exercises the user created.'),
        ...pagingFields,
      }),
    },
    async (args) => {
      try {
        const page = await client.get<Schemas['CursorPageExerciseResponse']>('/exercises', args)
        return textResult(formatExercisePage(page))
      } catch (err) {
        return toolError(err, SCOPE)
      }
    },
  )

  server.registerTool(
    'get_exercise',
    {
      title: 'Get exercise',
      annotations: READ_TOOL,
      description: 'Returns the full detail of one exercise (instructions, muscles, equipment, licence) by its id.',
      inputSchema: z.object({ id }),
    },
    async (args) => {
      try {
        const exercise = await client.get<Schemas['ExerciseDetailResponse']>(`/exercises/${encodeURIComponent(args.id)}`)
        return textResult(formatExercise(exercise))
      } catch (err) {
        return toolError(err, SCOPE)
      }
    },
  )
}
