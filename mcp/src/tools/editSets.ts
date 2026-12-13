import type { McpServer } from '@modelcontextprotocol/server'
import type { components } from '../api/types.js'
import type { RepriseClient } from '../client/RepriseClient.js'
import { toolError } from '../client/errors.js'
import { formatSetEditPreview } from '../format/setEdits.js'
import { block } from '../format/text.js'
import { formatSessionWrite } from '../format/writes.js'
import { uuidv7 } from '../uuidv7.js'
import { confirmCall, isVersionConflict, missingVersion, NO_VERSION_TEXT, sessionStale, staleVersionResult } from './confirm.js'
import { errorResult, textResult } from './results.js'
import { composeSetEdit, setEditProblems } from './setEdit.js'
import { setEditSchema, type SetEditArgs } from './setEditSchemas.js'
import { CHANGE_TOOL } from './annotations.js'

type Session = components['schemas']['WorkoutSessionResponse']

const DESCRIPTION =
  'Changes, adds or removes sets in a logged workout session (draft or completed, any age). ' +
  'Positions are those get_workout_session and the preview show: exercise #n, set m. ' +
  'In changeSets a field you name replaces it, null clears it, and a field you omit stays as it is; addSets go at the end of their exercise. ' +
  'Exercises themselves are not changed here. ' +
  'If the session is being logged on a phone, let the phone sync first: unsynced phone edits and this change will conflict, and the app will ask which copy to keep. ' +
  'Previews by default (a read; nothing changes). To apply, call again with dryRun: false and the expectedVersion the preview showed; it writes only if the session is still at that version.'

/**
 * Registers `edit_session_sets`. PUT needs the whole session, so the confirm reads first and writes
 * only when that read is the previewed version (spec §4.5), then sends one PUT with If-Match.
 */
export function registerEditSessionSets(server: McpServer, client: RepriseClient, now: () => number = Date.now): void {
  server.registerTool(
    'edit_session_sets',
    { title: 'Edit session sets', annotations: CHANGE_TOOL, description: DESCRIPTION, inputSchema: setEditSchema },
    async (args: SetEditArgs) => {
      const refused = missingVersion(args)
      if (refused != null) return refused
      return editSets(client, args, now)
    },
  )
}

async function editSets(client: RepriseClient, args: SetEditArgs, now: () => number) {
  const path = `/workout-sessions/${encodeURIComponent(args.sessionId)}`
  let session: Session
  try {
    session = await client.get<Session>(path)
  } catch (err) {
    return toolError(err, 'sessions:read')
  }
  if (!args.dryRun && session.version !== args.expectedVersion) return sessionStale(session)
  const problems = setEditProblems(session, args)
  if (problems.length > 0) return errorResult(`${problems.join(' ')} Nothing was sent.`)
  const body = composeSetEdit({ session, args, newId: () => uuidv7(now), now })
  if (args.dryRun) {
    const confirm = session.version == null ? undefined : confirmCall('edit_session_sets', 'apply', session.version)
    const text = formatSetEditPreview(session, body, args, confirm)
    return textResult(session.version == null ? block([text, NO_VERSION_TEXT]) : text)
  }
  try {
    return textResult(formatSessionWrite(await client.put<Session>(path, body, { ifMatch: args.expectedVersion })))
  } catch (err) {
    return isVersionConflict(err) ? await staleVersionResult(client, args.sessionId) : toolError(err, 'sessions:write')
  }
}
