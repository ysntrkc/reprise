import type { McpServer } from '@modelcontextprotocol/server'
import type { components } from '../api/types.js'
import type { RepriseClient } from '../client/RepriseClient.js'
import { toolError } from '../client/errors.js'
import { formatDeletePreview, formatSessionWrite, formatUpdatePreview, type FieldChange } from '../format/writes.js'
import { block } from '../format/text.js'
import { confirmCall, isVersionConflict, missingVersion, NO_VERSION_TEXT, registerVersionedDelete, staleVersionResult } from './confirm.js'
import { resolvePlaceName } from './resolve.js'
import { textResult } from './results.js'
import { sessionDeleteSchema, sessionUpdateSchema, type ClearableField, type SessionDeleteArgs, type SessionUpdateArgs } from './writeSchemas.js'
import { CHANGE_TOOL } from './annotations.js'

type Schemas = components['schemas']
type Session = Schemas['WorkoutSessionResponse']
type Place = { id: string; name: string }

const SCOPE = 'sessions:write'
const READ_SCOPE = 'sessions:read'
const PLACES_SCOPE = 'places:read'

const UPDATE_DESCRIPTION =
  "Changes a workout session's own fields: date, place, start time, duration, perceived effort or note. Exercises, sets and status are not changed here. clearFields empties the note, place, start time, duration or perceived effort. " +
  'Previews by default (a read; nothing changes). To apply, call again with dryRun: false and the expectedVersion the preview showed; the change is written only if the session is still at that version.'

/** The PATCH body: exactly the named fields, with a place name already resolved to its id. */
function patchBody(args: SessionUpdateArgs, placeId: string | undefined): Record<string, unknown> {
  const body: Record<string, unknown> = {}
  if (args.performedOn != null) body['performedOn'] = args.performedOn
  if (placeId != null) body['placeId'] = placeId
  if (args.startedAt != null) body['startedAt'] = args.startedAt
  if (args.durationSeconds != null) body['durationSeconds'] = args.durationSeconds
  if (args.perceivedEffort != null) body['perceivedEffort'] = args.perceivedEffort
  if (args.note != null) body['note'] = args.note
  if (args.clearFields?.length) body['clearFields'] = [...new Set(args.clearFields)]
  return body
}

const sameInstant = (a: string | undefined, b: string): boolean => {
  if (a == null) return false
  const x = Date.parse(a)
  return !Number.isNaN(x) && x === Date.parse(b)
}

function changesFor(session: Session, args: SessionUpdateArgs, place: Place | undefined): FieldChange[] {
  const out: FieldChange[] = []
  const str = (v: string | number | null | undefined) => (v == null ? undefined : String(v))
  if (args.performedOn != null) out.push({ label: 'Date', current: str(session.performedOn), next: args.performedOn })
  if (place != null) {
    const next = place.name === place.id ? place.id : `${place.name} (id ${place.id})`
    out.push({ label: 'Place', current: session.placeId === place.id ? next : str(session.placeId), next })
  }
  if (args.startedAt != null) {
    out.push({ label: 'Started at', current: sameInstant(session.startedAt, args.startedAt) ? args.startedAt : str(session.startedAt), next: args.startedAt })
  }
  if (args.durationSeconds != null) out.push({ label: 'Duration (s)', current: str(session.durationSeconds), next: String(args.durationSeconds) })
  if (args.perceivedEffort != null) out.push({ label: 'Perceived effort', current: str(session.perceivedEffort), next: String(args.perceivedEffort) })
  if (args.note != null) out.push({ label: 'Note', current: str(session.note), next: args.note })
  const labels: Record<ClearableField, string> = { note: 'Note', placeId: 'Place', startedAt: 'Started at', durationSeconds: 'Duration (s)', perceivedEffort: 'Perceived effort' }
  for (const field of new Set(args.clearFields ?? [])) {
    const current = str(session[field])
    out.push({ label: labels[field], current: current ?? '(none)', next: current == null ? '(none)' : '(cleared)' })
  }
  return out
}

export function registerUpdateWorkoutSession(server: McpServer, client: RepriseClient, hasPlacesRead: boolean): void {
  server.registerTool(
    'update_workout_session',
    { title: 'Update workout session', annotations: CHANGE_TOOL, description: UPDATE_DESCRIPTION, inputSchema: sessionUpdateSchema(hasPlacesRead) },
    async (args: SessionUpdateArgs) => {
      const refused = missingVersion(args)
      if (refused != null) return refused
      let place: Place | undefined
      if (args.place != null) {
        try {
          const found = await resolvePlaceName(client, args.place)
          if (found.kind === 'choose') return textResult(found.text)
          place = { id: found.id, name: found.name }
        } catch (err) {
          return toolError(err, PLACES_SCOPE)
        }
      } else if (args.placeId != null) {
        place = { id: args.placeId, name: args.placeId }
      }
      if (args.dryRun) return await preview(client, args, place)
      try {
        const updated = await client.patch<Session>(`/workout-sessions/${encodeURIComponent(args.id)}`, patchBody(args, place?.id), { ifMatch: args.expectedVersion })
        return textResult(formatSessionWrite(updated))
      } catch (err) {
        return isVersionConflict(err) ? await staleVersionResult(client, args.id) : toolError(err, SCOPE)
      }
    },
  )
}

async function preview(client: RepriseClient, args: SessionUpdateArgs, place: Place | undefined) {
  let session: Session
  try {
    session = await client.get<Session>(`/workout-sessions/${encodeURIComponent(args.id)}`)
  } catch (err) {
    return toolError(err, READ_SCOPE)
  }
  const changes = changesFor(session, args, place)
  if (session.version == null) return textResult(block([formatUpdatePreview(session, changes, undefined), NO_VERSION_TEXT]))
  return textResult(formatUpdatePreview(session, changes, confirmCall('update_workout_session', 'apply', session.version)))
}

const DELETE_DESCRIPTION =
  'Deletes one workout session with all its exercises and sets. Nothing in Reprise can restore it. ' +
  'Previews by default (a read; nothing changes). To delete, call again with dryRun: false and the expectedVersion the preview showed; it is deleted only if the session is still at that version.'

export function registerDeleteWorkoutSession(server: McpServer, client: RepriseClient): void {
  registerVersionedDelete(server, client, {
    name: 'delete_workout_session',
    title: 'Delete workout session',
    description: DELETE_DESCRIPTION,
    inputSchema: sessionDeleteSchema,
    noun: 'session',
    collection: '/workout-sessions',
    scope: SCOPE,
    readScope: READ_SCOPE,
    id: (args: SessionDeleteArgs) => args.id,
    preview: (session: Session) =>
      textResult(
        session.version == null
          ? block([formatDeletePreview(session, undefined), NO_VERSION_TEXT])
          : formatDeletePreview(session, confirmCall('delete_workout_session', 'delete', session.version)),
      ),
    stale: staleVersionResult,
  })
}
