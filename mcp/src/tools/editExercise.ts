import type { CallToolResult, McpServer } from '@modelcontextprotocol/server'
import type { components } from '../api/types.js'
import type { RepriseClient } from '../client/RepriseClient.js'
import { ApiError, toolError } from '../client/errors.js'
import { block } from '../format/text.js'
import { confirmCall, isVersionConflict, missingVersion, registerVersionedDelete, staleResult, versionNow } from './confirm.js'
import {
  EDITABLE,
  exerciseDeleteSchema,
  exerciseUpdateSchema,
  type ExerciseDeleteArgs,
  type ExerciseUpdateArgs,
} from './exerciseSchemas.js'
import { errorResult, textResult } from './results.js'
import { CHANGE_TOOL } from './annotations.js'

type Schemas = components['schemas']
type ExerciseDetailResponse = Schemas['ExerciseDetailResponse']

const SCOPE = 'exercises:write'
const READ_SCOPE = 'exercises:read'

const UPDATE_DESCRIPTION =
  "Changes a custom exercise's fields: name, defaultKind, equipment, category, primaryMuscles, secondaryMuscles or instructions. Catalogue exercises cannot be changed. " +
  'clearFields empties equipment, category, primaryMuscles, secondaryMuscles or instructions. ' +
  'Previews by default (a read; nothing changes). To apply, call again with dryRun: false and the expectedVersion the preview showed; the change is written only if the exercise is still at that version.'

const DELETE_DESCRIPTION =
  'Deletes one custom exercise. Deleting removes it from your exercise list and search; past sessions and routines that used it stay readable. Catalogue exercises cannot be deleted. Nothing in Reprise can restore it. ' +
  'Previews by default (a read; nothing changes). To delete, call again with dryRun: false and the expectedVersion the preview showed; it is deleted only if the exercise is still at that version.'

const NO_VERSION_TEXT =
  'The server did not report a version for this exercise, so it cannot be changed safely; nothing was written.'
const STALE_LEAD = 'The exercise changed since it was previewed; nothing was written.'
const CATALOGUE_UPDATE_REFUSAL = 'Catalogue exercises cannot be changed; create_custom_exercise makes your own copy.'
const CATALOGUE_DELETE_REFUSAL = 'Catalogue exercises cannot be deleted.'

const isCatalogueRefusal = (err: unknown): boolean =>
  err instanceof ApiError && err.status === 403 && err.detail === 'Catalogue exercises cannot be modified'

const LABELS: Record<(typeof EDITABLE)[number], string> = {
  name: 'Name',
  defaultKind: 'Kind',
  equipment: 'Equipment',
  category: 'Category',
  primaryMuscles: 'Primary muscles',
  secondaryMuscles: 'Secondary muscles',
  instructions: 'Instructions',
}

function formatValue(v: string | string[] | undefined): string {
  if (Array.isArray(v)) {
    return v.length > 0 ? v.join(', ') : '(none)'
  }
  return v && v.length > 0 ? v : '(none)'
}

function changes(row: ExerciseDetailResponse, args: ExerciseUpdateArgs): string[] {
  const out: string[] = []
  for (const k of EDITABLE) {
    const val = args[k]
    if (val !== undefined) {
      const current = formatValue(row[k])
      const next = Array.isArray(val) ? val.join(', ') : val
      out.push(`${LABELS[k]}: ${current} → ${next}`)
    }
  }
  for (const k of new Set(args.clearFields ?? [])) {
    const raw = row[k]
    const isEmpty = raw == null || raw === '' || (Array.isArray(raw) && raw.length === 0)
    if (isEmpty) {
      out.push(`${LABELS[k]}: (none) (unchanged)`)
    } else {
      out.push(`${LABELS[k]}: ${formatValue(raw)} → (cleared)`)
    }
  }
  return out
}

function patchBody(args: ExerciseUpdateArgs): Record<string, unknown> {
  const body: Record<string, unknown> = {}
  for (const k of EDITABLE) {
    if (args[k] !== undefined) {
      body[k] = args[k]
    }
  }
  const textClears = [
    ...new Set(args.clearFields?.filter((f): f is 'equipment' | 'category' => f === 'equipment' || f === 'category')),
  ]
  if (textClears.length > 0) {
    body['clearFields'] = textClears
  }
  for (const listField of ['primaryMuscles', 'secondaryMuscles', 'instructions'] as const) {
    if (args.clearFields?.includes(listField)) body[listField] = []
  }
  return body
}

const exerciseStale = (client: RepriseClient, id: string): Promise<CallToolResult> =>
  staleResult<ExerciseDetailResponse>(client, `/exercises/${encodeURIComponent(id)}`, STALE_LEAD, versionNow)

function formatExerciseUpdate(saved: ExerciseDetailResponse): string {
  const version = saved.version == null ? '' : ` Version ${String(saved.version)}.`
  return block([
    `Updated ${saved.name ?? 'Unnamed exercise'} (id ${saved.id ?? 'unknown'}), ${saved.defaultKind ?? 'STRENGTH'}.${version}`,
    'The Reprise app shows this after its next sync.',
  ])
}

function previewUpdate(row: ExerciseDetailResponse, args: ExerciseUpdateArgs): CallToolResult {
  if (row.source !== 'USER') {
    return errorResult(CATALOGUE_UPDATE_REFUSAL)
  }
  const diffs = changes(row, args)
  const followUp =
    row.version == null
      ? NO_VERSION_TEXT
      : confirmCall('update_custom_exercise', 'apply', row.version)
  return textResult(
    block([
      'Preview — nothing has been changed.',
      `Exercise: ${row.name ?? 'Unnamed exercise'} (id ${row.id ?? 'unknown'})`,
      ...diffs,
      followUp,
    ]),
  )
}

export function registerUpdateCustomExercise(server: McpServer, client: RepriseClient): void {
  server.registerTool(
    'update_custom_exercise',
    { title: 'Update custom exercise', annotations: CHANGE_TOOL, description: UPDATE_DESCRIPTION, inputSchema: exerciseUpdateSchema },
    async (args: ExerciseUpdateArgs) => {
      const refused = missingVersion(args)
      if (refused != null) return refused
      if (args.dryRun) {
        try {
          const row = await client.get<ExerciseDetailResponse>(`/exercises/${encodeURIComponent(args.id)}`)
          return previewUpdate(row, args)
        } catch (err) {
          return toolError(err, READ_SCOPE)
        }
      }
      try {
        const updated = await client.patch<ExerciseDetailResponse>(
          `/exercises/${encodeURIComponent(args.id)}`,
          patchBody(args),
          { ifMatch: args.expectedVersion },
        )
        return textResult(formatExerciseUpdate(updated))
      } catch (err) {
        if (isCatalogueRefusal(err)) {
          return errorResult(CATALOGUE_UPDATE_REFUSAL)
        }
        if (isVersionConflict(err)) return await exerciseStale(client, args.id)
        return toolError(err, SCOPE)
      }
    },
  )
}

function previewDelete(row: ExerciseDetailResponse): CallToolResult {
  if (row.source !== 'USER') {
    return errorResult(CATALOGUE_DELETE_REFUSAL)
  }
  const followUp =
    row.version == null
      ? NO_VERSION_TEXT
      : confirmCall('delete_custom_exercise', 'delete', row.version)
  return textResult(
    block([
      'Preview — nothing has been deleted.',
      `${row.name ?? 'Unnamed exercise'} (id ${row.id ?? 'unknown'}), version ${row.version == null ? 'unknown' : String(row.version)}.`,
      'Deleting removes it from your exercise list and search; past sessions and routines that used it stay readable. Nothing in Reprise can restore it.',
      followUp,
    ]),
  )
}

export function registerDeleteCustomExercise(server: McpServer, client: RepriseClient): void {
  registerVersionedDelete(server, client, {
    name: 'delete_custom_exercise',
    title: 'Delete custom exercise',
    description: DELETE_DESCRIPTION,
    inputSchema: exerciseDeleteSchema,
    noun: 'exercise',
    collection: '/exercises',
    scope: SCOPE,
    readScope: READ_SCOPE,
    id: (args: ExerciseDeleteArgs) => args.id,
    preview: previewDelete,
    stale: exerciseStale,
    refusal: (err) => (isCatalogueRefusal(err) ? errorResult(CATALOGUE_DELETE_REFUSAL) : undefined),
  })
}
