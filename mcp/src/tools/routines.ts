import type { McpServer } from '@modelcontextprotocol/server'
import * as z from 'zod/v4'
import type { components } from '../api/types.js'
import type { RepriseClient } from '../client/RepriseClient.js'
import { toolError } from '../client/errors.js'
import { formatRoutine, formatRoutinePage } from '../format/routines.js'
import { id, pagingFields } from './schemas.js'
import { textResult } from './results.js'
import { READ_TOOL } from './annotations.js'

type Schemas = components['schemas']

const SCOPE = 'routines:read'

export function registerRoutineTools(server: McpServer, client: RepriseClient): void {
  server.registerTool(
    'list_routines',
    {
      title: 'List routines',
      annotations: READ_TOOL,
      description:
        'Lists the user\'s workout routines (templates); archived ones are hidden unless includeArchived is true. Returns one page; pass nextCursor as cursor to continue.',
      inputSchema: z.object({ includeArchived: z.boolean().optional(), ...pagingFields }),
    },
    async (args) => {
      try {
        const page = await client.get<Schemas['CursorPageRoutineSummaryResponse']>('/routines', args)
        return textResult(formatRoutinePage(page))
      } catch (err) {
        return toolError(err, SCOPE)
      }
    },
  )

  server.registerTool(
    'get_routine',
    {
      title: 'Get routine',
      annotations: READ_TOOL,
      description: 'Returns one routine with its ordered exercises and targets, by routine id.',
      inputSchema: z.object({ id }),
    },
    async (args) => {
      try {
        const routine = await client.get<Schemas['RoutineDetailResponse']>(`/routines/${encodeURIComponent(args.id)}`)
        return textResult(formatRoutine(routine))
      } catch (err) {
        return toolError(err, SCOPE)
      }
    },
  )
}
