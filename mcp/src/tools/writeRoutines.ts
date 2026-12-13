import type { McpServer } from '@modelcontextprotocol/server'
import type { components } from '../api/types.js'
import type { RepriseClient } from '../client/RepriseClient.js'
import { toolError } from '../client/errors.js'
import { formatRoutineCreatePreview, formatRoutineFromSessionPreview, formatRoutineWrite } from '../format/routines.js'
import { uuidv7 } from '../uuidv7.js'
import { chooseText, ResolveFailure, resolveExerciseEntries, resolvePlace } from './resolve.js'
import { errorResult, textResult } from './results.js'
import { newPerSetTargets, perSetShapeProblem } from './routineEdit.js'
import {
  routineCreateSchema,
  routineFromSessionSchema,
  type NewRoutineEntryArgs,
  type RoutineCreateArgs,
  type RoutineFromSessionArgs,
} from './routineSchemas.js'
import { CREATE_TOOL } from './annotations.js'

type Schemas = components['schemas']

const SCOPE = 'routines:write'
const PLACES_SCOPE = 'places:read'
const NOT_SAVED = 'Nothing has been saved; no routine was created.'

const CREATE_DESCRIPTION =
  'Creates a workout routine (a reusable template) with exercises and targets. Previews by default: nothing is saved until you call again with dryRun: false and the id from the preview. ' +
  'Names are resolved first; an ambiguous name returns candidates and saves nothing.'

const FROM_SESSION_DESCRIPTION =
  "Turns a logged workout session into a reusable routine, composed by the server (targets from the session's non-warm-up sets; weights are never carried). " +
  'Previews by default (the server composes the routine and stores nothing); nothing is saved until you call again with dryRun: false and the id from the preview.'

function entryPayload(e: NewRoutineEntryArgs, exerciseId: string, index: number, now: () => number): Schemas['RoutineExerciseFields'] {
  const t = newPerSetTargets(e)
  const fields: Partial<NewRoutineEntryArgs> = {
    ...e,
    targetSets: t.targetSets ?? undefined,
    targetReps: t.targetReps ?? undefined,
    targetSetReps: t.targetSetReps ?? undefined,
    targetWeightKg: t.targetWeightKg ?? undefined,
    targetSetWeightsKg: t.targetSetWeightsKg ?? undefined,
  }
  delete fields.exerciseId
  delete fields.exerciseName
  return { id: uuidv7(now), exerciseId, orderIndex: index, ...fields }
}

/**
 * Registers `create_routine`. Names resolve first; the preview sends nothing, and the confirmation
 * posts the same body with the id the preview named, so a repeated confirm is a 409, not a second
 * routine. `clientUpdatedAt` is never sent from this tool.
 */
export function registerCreateRoutine(server: McpServer, client: RepriseClient, scopes: ReadonlySet<string>, now: () => number = Date.now): void {
  server.registerTool(
    'create_routine',
    { title: 'Create routine', annotations: CREATE_TOOL, description: CREATE_DESCRIPTION, inputSchema: routineCreateSchema(scopes.has('exercises:read'), scopes.has(PLACES_SCOPE)) },
    async (args: RoutineCreateArgs) => {
      try {
        const exercises = await resolveExerciseEntries(client, args.exercises)
        const place = await resolvePlace(client, args.place, args.placeId)
        if ('choose' in exercises || typeof place === 'string') return textResult(chooseText(exercises, place, NOT_SAVED))
        const id = args.id ?? uuidv7(now)
        const entries = args.exercises.map((e, i) => entryPayload(e, exercises.ids[i] ?? '', i, now))
        const problem = perSetShapeProblem(entries)
        if (problem != null) return errorResult(problem)
        const payload: Schemas['CreateRoutineRequest'] = {
          id,
          name: args.name,
          description: args.description,
          placeId: place?.id,
          exercises: entries,
        }
        if (args.dryRun) {
          const followUp = `To save, call create_routine again with the same arguments plus dryRun: false and id: "${id}"`
          return textResult(formatRoutineCreatePreview(payload, exercises.names, place?.name, followUp))
        }
        return textResult(formatRoutineWrite(await client.post<Schemas['RoutineDetailResponse']>('/routines', payload)))
      } catch (err) {
        if (err instanceof ResolveFailure) return toolError(err.cause, err.scope)
        return toolError(err, SCOPE)
      }
    },
  )
}

/**
 * Registers `create_routine_from_session`. The server composes the routine: a dryRun=true POST is
 * the preview and stores nothing. An id (given, or generated at preview) goes in both bodies.
 */
export function registerCreateRoutineFromSession(server: McpServer, client: RepriseClient, now: () => number = Date.now): void {
  server.registerTool(
    'create_routine_from_session',
    { title: 'Create routine from session', annotations: CREATE_TOOL, description: FROM_SESSION_DESCRIPTION, inputSchema: routineFromSessionSchema },
    async (args: RoutineFromSessionArgs) => {
      try {
        const id = args.id ?? uuidv7(now)
        const body: Schemas['DraftRoutineRequest'] = { id, name: args.name, description: args.description }
        const response = await client.post<Schemas['RoutineDetailResponse']>(`/routines/from-session/${encodeURIComponent(args.sessionId)}`, body, {
          query: { dryRun: args.dryRun },
        })
        if (!args.dryRun) return textResult(formatRoutineWrite(response))
        const followUp = `To save, call create_routine_from_session again with the same arguments plus dryRun: false and id: "${id}"`
        return textResult(formatRoutineFromSessionPreview(response, followUp))
      } catch (err) {
        return toolError(err, SCOPE)
      }
    },
  )
}
