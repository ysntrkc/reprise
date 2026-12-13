import type { McpServer } from '@modelcontextprotocol/server'
import * as z from 'zod/v4'
import type { components } from '../api/types.js'
import type { RepriseClient } from '../client/RepriseClient.js'
import { toolError } from '../client/errors.js'
import { formatSymptoms, ISSUE_PAGE } from '../format/symptoms.js'
import { cursor, dateRangeFields, daysBefore, utcToday } from './schemas.js'
import { BODY_REGIONS } from './symptomSchemas.js'
import { textResult } from './results.js'
import { READ_TOOL } from './annotations.js'

type Schemas = components['schemas']

const DESCRIPTION =
  "Lists the user's symptom diary entries (date, body region, severity 0-10, description, linked issue), newest first, " +
  'and their open issues with ids. With no range it covers the last 30 days. Returns one page; follow the continuation line to read more. ' +
  'This is health data; use it only for what the user asked.'

/**
 * Registers `list_symptoms` (`symptoms:read`). With neither date given, only `from` is bounded (30
 * UTC days back, today included): the server accepts dates up to today in UTC+14, so an upper bound
 * of today in UTC could hide a legitimately stored entry.
 */
export function registerListSymptoms(server: McpServer, client: RepriseClient, today: () => string = utcToday): void {
  server.registerTool(
    'list_symptoms',
    {
      title: 'List symptoms',
      annotations: READ_TOOL,
      description: DESCRIPTION,
      inputSchema: z.strictObject({
        ...dateRangeFields,
        cursor: cursor.optional(),
        bodyRegion: z.enum(BODY_REGIONS).optional().describe('Only entries for this body region.'),
        minSeverity: z.number().int().min(0).max(10).optional().describe('Only entries at or above this severity, 0-10.'),
      }),
    },
    async (args) => {
      const from = args.from ?? (args.to === undefined ? daysBefore(today(), 29) : undefined)
      try {
        const entries = await client.get<Schemas['CursorPageSymptomEntryResponse']>('/symptoms', {
          from,
          to: args.to,
          cursor: args.cursor,
          bodyRegion: args.bodyRegion,
          minSeverity: args.minSeverity,
        })
        const issues = await client.get<Schemas['CursorPageSymptomIssueResponse']>('/symptom-issues', { limit: ISSUE_PAGE })
        return textResult(formatSymptoms(entries, issues, from, args.to, { bodyRegion: args.bodyRegion, minSeverity: args.minSeverity }))
      } catch (err) {
        return toolError(err, 'symptoms:read')
      }
    },
  )
}
