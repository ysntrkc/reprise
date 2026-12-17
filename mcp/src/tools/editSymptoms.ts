import type { CallToolResult, McpServer } from '@modelcontextprotocol/server'
import * as z from 'zod/v4'
import type { components } from '../api/types.js'
import type { RepriseClient } from '../client/RepriseClient.js'
import { toolError } from '../client/errors.js'
import { block } from '../format/text.js'
import { CHANGE_TOOL } from './annotations.js'
import {
  confirmCall, EXPECTED_VERSION_MESSAGE, expectedVersionField, isVersionConflict, missingVersion,
  registerVersionedDelete, requireExpectedVersion, staleResult, versionNow,
} from './confirm.js'
import { textResult } from './results.js'
import { dryRunField, id, isoDate } from './schemas.js'
import { BODY_REGIONS } from './symptomSchemas.js'

type Entry = components['schemas']['SymptomEntryResponse']
type PatchBody = components['schemas']['PatchSymptomEntryRequest']

const READ_SCOPE = 'symptoms:read'
const WRITE_SCOPE = 'symptoms:write'
const NO_VERSION = 'The server did not report a version for this symptom entry, so it cannot be changed safely; nothing was written.'
const STALE_LEAD = 'The symptom entry changed since it was previewed; nothing was written.'

const CLEARABLE = [
  'description', 'issueId', 'relatedSessionId', 'relatedExerciseId', 'customExerciseName',
] as const satisfies NonNullable<PatchBody['clearFields']>
const EDITABLE = ['occurredOn', 'bodyRegion', 'severity', ...CLEARABLE] as const
const LABELS: Record<Exclude<keyof PatchBody, 'clearFields'>, string> = {
  occurredOn: 'Date',
  bodyRegion: 'Body region',
  severity: 'Severity',
  description: 'Description',
  issueId: 'Issue id',
  relatedSessionId: 'Session id',
  relatedExerciseId: 'Exercise id',
  customExerciseName: 'Custom exercise name',
}

const target = {
  id: id.describe('The symptom entry id, as shown by list_symptoms.'),
  dryRun: dryRunField(),
  expectedVersion: expectedVersionField,
}

const updateSchema = z.strictObject({
  ...target,
  occurredOn: isoDate.optional(),
  bodyRegion: z.enum(BODY_REGIONS).optional(),
  severity: z.number().int().min(0).max(10).optional(),
  description: z.string().min(1, 'To remove the description, use clearFields: ["description"].').max(2000).optional(),
  issueId: id.optional(),
  relatedSessionId: id.optional(),
  relatedExerciseId: id.optional(),
  customExerciseName: z.string().max(120).optional(),
  clearFields: z.array(z.enum(CLEARABLE)).optional(),
})
  .refine(requireExpectedVersion, EXPECTED_VERSION_MESSAGE)
  .refine((a) => EDITABLE.some((field) => a[field] !== undefined) || (a.clearFields?.length ?? 0) > 0,
    'Give at least one field to change or clear.')
  .refine((a) => !a.clearFields?.some((field) => a[field] !== undefined),
    'Do not set and clear the same field.')
  .refine((a) => a.relatedExerciseId === undefined || a.customExerciseName === undefined,
    'Give at most one of relatedExerciseId or customExerciseName.')

const deleteSchema = z.strictObject(target).refine(requireExpectedVersion, EXPECTED_VERSION_MESSAGE)

type UpdateArgs = z.output<typeof updateSchema>
type DeleteArgs = z.output<typeof deleteSchema>
type Patch = Omit<UpdateArgs, keyof typeof target>

const entryPath = (id: string): string => `/symptoms/${encodeURIComponent(id)}`
const stale = (client: RepriseClient, id: string): Promise<CallToolResult> =>
  staleResult<Entry>(client, entryPath(id), STALE_LEAD, versionNow)

function currentEntry(row: Entry, id: string): string[] {
  return [
    `Symptom entry ${id}, version ${row.version ?? 'unknown'}.`,
    ...EDITABLE.map((field) => `${LABELS[field]}: ${row[field] ?? '(none)'}`),
  ]
}

function changes(row: Entry, patch: Patch): string[] {
  return EDITABLE.flatMap((field) => {
    const current = row[field] ?? '(none)'
    if (patch[field] !== undefined) return [`${LABELS[field]}: ${current} → ${patch[field]}`]
    if (patch.clearFields?.some((cleared) => cleared === field)) return [`${LABELS[field]}: ${current} → (cleared)`]
    return []
  })
}

/** The server refuses an entry linking both kinds of exercise; say which field to clear before confirming. */
function exerciseClash(row: Entry, patch: Patch): string | null {
  const keeps = (field: 'relatedExerciseId' | 'customExerciseName'): boolean =>
    patch[field] !== undefined || (row[field] != null && !(patch.clearFields ?? []).includes(field))
  if (!keeps('relatedExerciseId') || !keeps('customExerciseName')) return null
  const clear = patch.customExerciseName !== undefined ? 'relatedExerciseId' : 'customExerciseName'
  return 'An entry links an exercise or a custom exercise name, not both, so this change would be refused. ' +
    `Add clearFields: ["${clear}"] and preview again; nothing was written.`
}

export function registerUpdateSymptom(server: McpServer, client: RepriseClient): void {
  server.registerTool('update_symptom', {
    title: 'Update symptom',
    description: 'Changes one symptom entry. Previews the current entry and changes by default; to apply, ' +
      'use dryRun: false and the expectedVersion from the preview. Use clearFields to remove optional text or links. ' +
      'Needs symptoms:read and symptoms:write.',
    annotations: CHANGE_TOOL,
    inputSchema: updateSchema,
  }, async (args: UpdateArgs) => {
    const refused = missingVersion(args)
    if (refused != null) return refused
    const { id, expectedVersion, dryRun, ...patch } = args
    if (dryRun) {
      try {
        const row = await client.get<Entry>(entryPath(id))
        return textResult(block([
          'Preview — nothing has been changed.',
          ...currentEntry(row, id),
          'Proposed changes:',
          ...changes(row, patch),
          exerciseClash(row, patch)
            ?? (row.version == null ? NO_VERSION : confirmCall('update_symptom', 'apply', row.version)),
        ]))
      } catch (err) {
        return toolError(err, READ_SCOPE)
      }
    }
    try {
      const saved = await client.patch<Entry>(entryPath(id), patch, { ifMatch: expectedVersion })
      return textResult(`Updated symptom entry ${id}, version ${saved.version ?? 'unknown'}. The Reprise app shows this after its next sync.`)
    } catch (err) {
      if (isVersionConflict(err)) return await stale(client, id)
      return toolError(err, WRITE_SCOPE)
    }
  })
}

export function registerDeleteSymptom(server: McpServer, client: RepriseClient): void {
  registerVersionedDelete<DeleteArgs, Entry>(server, client, {
    name: 'delete_symptom',
    title: 'Delete symptom',
    description: 'Deletes one symptom entry, not its linked issue. Previews the current entry by default; ' +
      'to delete, use dryRun: false and the expectedVersion from the preview. Needs symptoms:read and symptoms:write.',
    inputSchema: deleteSchema,
    noun: 'symptom entry',
    collection: '/symptoms',
    scope: WRITE_SCOPE,
    readScope: READ_SCOPE,
    id: (args) => args.id,
    preview: (row) => textResult(block([
      'Preview — nothing has been deleted.',
      ...currentEntry(row, row.id ?? 'unknown'),
      'Deleting removes this entry from your diary after sync; its linked issue is not deleted.',
      row.version == null ? NO_VERSION : confirmCall('delete_symptom', 'delete', row.version),
    ])),
    stale,
  })
}