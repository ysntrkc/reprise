import type { McpServer } from '@modelcontextprotocol/server'
import * as z from 'zod/v4'
import type { components } from '../api/types.js'
import type { RepriseClient } from '../client/RepriseClient.js'
import { toolError } from '../client/errors.js'
import { formatMeasurementPage } from '../format/measurements.js'
import { dateRangeFields, pagingFields } from './schemas.js'
import { textResult } from './results.js'
import { READ_TOOL } from './annotations.js'

type Schemas = components['schemas']

export function registerMeasurementTools(server: McpServer, client: RepriseClient): void {
  server.registerTool(
    'list_body_measurements',
    {
      title: 'List body measurements',
      annotations: READ_TOOL,
      description:
        'Lists the user\'s body measurements (weight, body fat, circumferences), newest first, optionally within a date range. Returns one page; pass nextCursor as cursor to continue.',
      inputSchema: z.object({ ...dateRangeFields, ...pagingFields }),
    },
    async (args) => {
      try {
        const page = await client.get<Schemas['CursorPageBodyMeasurementResponse']>('/body-measurements', args)
        return textResult(formatMeasurementPage(page))
      } catch (err) {
        return toolError(err, 'measurements:read')
      }
    },
  )
}
