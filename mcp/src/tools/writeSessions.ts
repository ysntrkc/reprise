import type { McpServer } from '@modelcontextprotocol/server'
import type { components } from '../api/types.js'
import type { RepriseClient } from '../client/RepriseClient.js'
import { toolError } from '../client/errors.js'
import {
  formatCompletionPreview,
  formatRoutineDraftPreview,
  formatSessionPreview,
  formatSessionWrite,
  type CreateSessionPayload,
  type ResolvedLabels,
} from '../format/writes.js'
import { block } from '../format/text.js'
import { uuidv7 } from '../uuidv7.js'
import { confirmCall, isVersionConflict, missingVersion, NO_VERSION_TEXT, staleVersionResult } from './confirm.js'
import { chooseText, resolveExerciseEntries, ResolveFailure, resolvePlace } from './resolve.js'
import { textResult } from './results.js'
import {
  routineDraftSchema,
  sessionCompleteSchema,
  sessionCreateSchema,
  type RoutineDraftArgs,
  type SessionCompleteArgs,
  type SessionCreateArgs,
  type SessionExerciseArgs,
  type SessionSetArgs,
} from './writeSchemas.js'
import { CHANGE_TOOL, CREATE_TOOL } from './annotations.js'

type Schemas = components['schemas']
type ExercisePayload = NonNullable<CreateSessionPayload['exercises']>[number]
type SetPayload = NonNullable<ExercisePayload['sets']>[number]

const SCOPE = 'sessions:write'
const EXERCISES_SCOPE = 'exercises:read'
const PLACES_SCOPE = 'places:read'
const READ_SCOPE = 'sessions:read'
const NOT_SAVED = 'Nothing has been saved; no session was created.'

// Bodies go through JSON.stringify, which leaves out an undefined field, so the API applies its default.
function setPayload(s: SessionSetArgs, index: number): SetPayload {
  return {
    setIndex: index,
    setType: s.setType,
    reps: s.reps,
    weightKg: s.weightKg,
    perSide: s.perSide,
    durationSeconds: s.durationSeconds,
    distanceKm: s.distanceKm,
    rpm: s.rpm,
    rir: s.rir,
    rpe: s.rpe,
    restSeconds: s.restSeconds,
    note: s.note,
  }
}

function exercisePayload(e: SessionExerciseArgs, exerciseId: string, index: number): ExercisePayload {
  return { exerciseId, orderIndex: index, kind: e.kind, bodyweight: e.bodyweight, note: e.note, sets: e.sets.map(setPayload) }
}

/**
 * The one composer behind preview and write: the exact `POST /workout-sessions` body. Order and
 * set indexes are sent densely from list order (the server sorts and renumbers). `routineId` and
 * `clientUpdatedAt` are never sent from this tool.
 */
function composePayload(
  args: SessionCreateArgs,
  exerciseIds: readonly string[],
  placeId: string | undefined,
  id: string,
  completedAt: string | undefined,
): CreateSessionPayload {
  return {
    id,
    performedOn: args.performedOn,
    status: args.status,
    placeId,
    startedAt: args.startedAt,
    completedAt,
    durationSeconds: args.durationSeconds,
    perceivedEffort: args.perceivedEffort,
    note: args.note,
    exercises: args.exercises.map((e, i) => exercisePayload(e, exerciseIds[i] ?? '', i)),
  }
}

const DESCRIPTION =
  'Logs a workout session with its exercises and sets. Previews by default: nothing is saved until you call again with dryRun: false ' +
  'and the id from the preview. Names are resolved first; an ambiguous name returns candidates and saves nothing.'

/**
 * Registers `create_workout_session`. The scope set decides the schema variant: by-name exercise
 * input needs `exercises:read` and by-name place input needs `places:read`.
 */
export function registerCreateWorkoutSession(
  server: McpServer,
  client: RepriseClient,
  scopes: ReadonlySet<string>,
  now: () => number = Date.now,
): void {
  const inputSchema = sessionCreateSchema(scopes.has(EXERCISES_SCOPE), scopes.has(PLACES_SCOPE))
  server.registerTool(
    'create_workout_session',
    { title: 'Create workout session', annotations: CREATE_TOOL, description: DESCRIPTION, inputSchema },
    async (args: SessionCreateArgs) => {
      try {
        // Every name resolves before anything else happens; a name that needs choosing sends nothing.
        const exercises = await resolveExerciseEntries(client, args.exercises)
        const place = await resolvePlace(client, args.place, args.placeId)
        if ('choose' in exercises || typeof place === 'string') return textResult(chooseText(exercises, place, NOT_SAVED))
        const id = args.id ?? uuidv7(now)
        const captured = args.completedAt === undefined && args.status === 'COMPLETED' ? new Date(now()).toISOString() : undefined
        const payload = composePayload(args, exercises.ids, place?.id, id, args.completedAt ?? captured)
        const labels: ResolvedLabels = { place, exercises: exercises.ids.map((exerciseId, i) => ({ id: exerciseId, name: exercises.names[i] })) }
        if (args.dryRun) return textResult(formatSessionPreview(payload, labels, captured))
        const response = await client.post<Schemas['WorkoutSessionResponse']>('/workout-sessions', payload)
        return textResult(formatSessionWrite(response))
      } catch (err) {
        if (err instanceof ResolveFailure) return toolError(err.cause, err.scope)
        return toolError(err, SCOPE)
      }
    },
  )
}

const ROUTINE_DESCRIPTION =
  'Drafts a workout session from a routine, composed by the server. Previews by default (the server composes the draft and stores nothing); ' +
  'nothing is saved until you call again with dryRun: false and the id from the preview. The session is always a DRAFT; use complete_workout_session to finish it.'

/**
 * Registers `create_session_from_routine`. The server composes the draft: a dryRun=true POST is
 * the preview and stores nothing. The tool always sends an id (given, or generated at preview) in
 * both bodies, so the preview and the confirmation name the same row and a repeated confirm is a
 * 409 rather than a second session.
 */
export function registerCreateSessionFromRoutine(
  server: McpServer,
  client: RepriseClient,
  hasPlacesRead: boolean,
  now: () => number = Date.now,
): void {
  server.registerTool(
    'create_session_from_routine',
    { title: 'Create session from routine', annotations: CREATE_TOOL, description: ROUTINE_DESCRIPTION, inputSchema: routineDraftSchema(hasPlacesRead) },
    async (args: RoutineDraftArgs) => {
      try {
        const place = await resolvePlace(client, args.place, args.placeId)
        if (typeof place === 'string') return textResult(`${place}\n${NOT_SAVED}`)
        const id = args.id ?? uuidv7(now)
        const body: Schemas['DraftSessionRequest'] = { id, performedOn: args.performedOn, placeId: place?.id, note: args.note }
        const response = await client.post<Schemas['WorkoutSessionResponse']>(`/workout-sessions/from-routine/${args.routineId}`, body, {
          query: { dryRun: args.dryRun },
        })
        if (!args.dryRun) return textResult(formatSessionWrite(response))
        const followUp = `To save, call create_session_from_routine again with the same arguments plus dryRun: false, id: "${id}"`
        return textResult(formatRoutineDraftPreview(response, followUp))
      } catch (err) {
        if (err instanceof ResolveFailure) return toolError(err.cause, err.scope)
        return toolError(err, SCOPE)
      }
    },
  )
}

const COMPLETE_DESCRIPTION =
  'Completes a draft workout session; the server stamps the completion time. Previews by default (a read; nothing changes). ' +
  'To complete, call again with dryRun: false and the expectedVersion the preview showed: the session is completed only if it is still at that version.'

/**
 * Registers `complete_workout_session`. A preview reads the session and names its version; the
 * confirmation sends that expectedVersion as `If-Match` in a single POST, with no read first, so
 * only the state the preview showed can be completed. A stale version is reported, never retried:
 * the one extra read after a conflict is diagnostic only.
 */
export function registerCompleteWorkoutSession(server: McpServer, client: RepriseClient): void {
  server.registerTool(
    'complete_workout_session',
    { title: 'Complete workout session', annotations: CHANGE_TOOL, description: COMPLETE_DESCRIPTION, inputSchema: sessionCompleteSchema },
    async (args: SessionCompleteArgs) => {
      if (args.dryRun) {
        let session: Schemas['WorkoutSessionResponse']
        try {
          session = await client.get<Schemas['WorkoutSessionResponse']>(`/workout-sessions/${args.id}`)
        } catch (err) {
          return toolError(err, READ_SCOPE)
        }
        if (session.version == null) return textResult(block([formatCompletionPreview(session, args.perceivedEffort, undefined), NO_VERSION_TEXT]))
        return textResult(formatCompletionPreview(session, args.perceivedEffort, confirmCall('complete_workout_session', 'complete', session.version)))
      }
      const refused = missingVersion(args)
      if (refused != null) return refused
      try {
        const done = await client.post<Schemas['WorkoutSessionResponse']>(
          `/workout-sessions/${args.id}/complete`,
          { perceivedEffort: args.perceivedEffort },
          { ifMatch: args.expectedVersion },
        )
        return textResult(formatSessionWrite(done))
      } catch (err) {
        return isVersionConflict(err) ? await staleVersionResult(client, args.id) : toolError(err, SCOPE)
      }
    },
  )
}
