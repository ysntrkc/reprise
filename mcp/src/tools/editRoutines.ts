import type { McpServer } from '@modelcontextprotocol/server'
import type { components } from '../api/types.js'
import type { RepriseClient } from '../client/RepriseClient.js'
import { toolError } from '../client/errors.js'
import { block } from '../format/text.js'
import { formatRoutineDeletePreview, formatRoutineUpdatePreview, formatRoutineWrite } from '../format/routines.js'
import { orderedExercises } from '../format/sessions.js'
import { uuidv7 } from '../uuidv7.js'
import { confirmCall, isVersionConflict, missingVersion, NO_ROUTINE_VERSION_TEXT, registerVersionedDelete, routineStale, staleRoutineResult } from './confirm.js'
import { chooseText, resolveExerciseEntries, ResolveFailure, resolvePlace } from './resolve.js'
import { errorResult, textResult } from './results.js'
import { accountingProblem, composeOrigins, composeReplace, perSetShapeProblem } from './routineEdit.js'
import {
  isKept,
  routineDeleteSchema,
  routineUpdateSchema,
  type NewRoutineEntryArgs,
  type RoutineDeleteArgs,
  type RoutineUpdateArgs,
} from './routineSchemas.js'
import { CHANGE_TOOL } from './annotations.js'

type Routine = components['schemas']['RoutineDetailResponse']

const SCOPE = 'routines:write'
const READ_SCOPE = 'routines:read'

const UPDATE_DESCRIPTION =
  'Changes a routine: its name, description, place or archived state, and its exercise list (add, remove, reorder, change targets). ' +
  'To change the list, give exercises as the complete new list: keep an entry with {from: n} using the positions get_routine or the preview shows, add one by exerciseId or exerciseName, and list every position you drop in removeExercises. ' +
  'Previews by default (a read; nothing changes). To apply, call again with dryRun: false and the expectedVersion the preview showed.'

/**
 * Registers `update_routine`. PUT needs the whole list, so the confirm reads first; it writes only
 * when that read is the previewed version (spec §4.5), then sends one PUT with If-Match.
 */
export function registerUpdateRoutine(server: McpServer, client: RepriseClient, scopes: ReadonlySet<string>, now: () => number = Date.now): void {
  server.registerTool(
    'update_routine',
    { title: 'Update routine', annotations: CHANGE_TOOL, description: UPDATE_DESCRIPTION, inputSchema: routineUpdateSchema(scopes.has('exercises:read'), scopes.has('places:read')) },
    async (args: RoutineUpdateArgs) => {
      const refused = missingVersion(args)
      if (refused != null) return refused
      try {
        return await updateRoutine(client, args, now)
      } catch (err) {
        if (err instanceof ResolveFailure) return toolError(err.cause, err.scope)
        return toolError(err, SCOPE)
      }
    },
  )
}

async function updateRoutine(client: RepriseClient, args: RoutineUpdateArgs, now: () => number) {
  const resolved = await resolveExerciseEntries(client, (args.exercises ?? []).filter((e): e is NewRoutineEntryArgs => !isKept(e)))
  const place = await resolvePlace(client, args.place)
  if ('choose' in resolved || typeof place === 'string') return textResult(chooseText(resolved, place, 'Nothing was changed.'))
  const path = `/routines/${encodeURIComponent(args.routineId)}`
  let routine: Routine
  try {
    routine = await client.get<Routine>(path)
  } catch (err) {
    return toolError(err, READ_SCOPE)
  }
  if (!args.dryRun && routine.version !== args.expectedVersion) return routineStale(routine.version)
  const count = orderedExercises(routine).length
  const problem = accountingProblem(count, args.exercises, args.removeExercises)
  if (problem != null) return errorResult(problem)
  const placeId = place != null ? place.id : args.placeId
  const body = composeReplace({ routine, args, newExerciseIds: resolved.ids, placeId, newId: () => uuidv7(now), now })
  const origins = composeOrigins(args, count)
  const perSetProblem = perSetShapeProblem(body.exercises, origins)
  if (perSetProblem != null) return errorResult(perSetProblem)
  if (args.dryRun) {
    const confirm = routine.version == null ? undefined : confirmCall('update_routine', 'apply', routine.version)
    const text = formatRoutineUpdatePreview(routine, body, origins, resolved.names, place?.name, args, confirm)
    return textResult(routine.version == null ? block([text, NO_ROUTINE_VERSION_TEXT]) : text)
  }
  try {
    return textResult(formatRoutineWrite(await client.put<Routine>(path, body, { ifMatch: args.expectedVersion })))
  } catch (err) {
    return isVersionConflict(err) ? await staleRoutineResult(client, args.routineId) : toolError(err, SCOPE)
  }
}

const DELETE_DESCRIPTION =
  'Deletes one routine with all its exercises. Nothing in Reprise can restore it; sessions already logged from it are kept. To hide it instead, use update_routine with archived: true. ' +
  'Previews by default (a read; nothing changes). To delete, call again with dryRun: false and the expectedVersion the preview showed; it is deleted only if the routine is still at that version.'

export function registerDeleteRoutine(server: McpServer, client: RepriseClient): void {
  registerVersionedDelete(server, client, {
    name: 'delete_routine',
    title: 'Delete routine',
    description: DELETE_DESCRIPTION,
    inputSchema: routineDeleteSchema,
    noun: 'routine',
    collection: '/routines',
    scope: SCOPE,
    readScope: READ_SCOPE,
    id: (args: RoutineDeleteArgs) => args.routineId,
    preview: (routine: Routine) =>
      textResult(
        routine.version == null
          ? block([formatRoutineDeletePreview(routine, undefined), NO_ROUTINE_VERSION_TEXT])
          : formatRoutineDeletePreview(routine, confirmCall('delete_routine', 'delete', routine.version)),
      ),
    stale: staleRoutineResult,
  })
}
