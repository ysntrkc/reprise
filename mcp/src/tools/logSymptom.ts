import type { McpServer } from '@modelcontextprotocol/server'
import type { components } from '../api/types.js'
import type { RepriseClient } from '../client/RepriseClient.js'
import { toolError } from '../client/errors.js'
import { formatSymptomEntry } from '../format/symptoms.js'
import { block, labelled } from '../format/text.js'
import { uuidv7 } from '../uuidv7.js'
import { lookup, ResolveFailure, resolveExerciseName } from './resolve.js'
import { textResult } from './results.js'
import { symptomLogSchema, type SymptomLogArgs } from './symptomSchemas.js'
import { CREATE_TOOL } from './annotations.js'

type Schemas = components['schemas']
type Payload = Schemas['CreateSymptomEntryRequest']

const SCOPE = 'symptoms:write'

const DESCRIPTION =
  "Logs one entry in the user's symptom diary (pain or discomfort: date, body region, severity 0-10, optional description and links). " +
  'Previews by default: nothing is saved until you call again with dryRun: false and the id from the preview. ' +
  'This stores health data; log only what the user asked you to.'

/** The one composer behind preview and write: the exact `POST /symptoms` body. */
function composePayload(args: SymptomLogArgs, id: string, exerciseId: string | undefined): Payload {
  return {
    id,
    occurredOn: args.occurredOn,
    bodyRegion: args.bodyRegion,
    severity: args.severity,
    description: args.description,
    issueId: args.issueId,
    relatedSessionId: args.relatedSessionId,
    relatedExerciseId: exerciseId,
    customExerciseName: args.customExerciseName,
  }
}

function preview(payload: Payload, exerciseName: string | undefined): string {
  const exercise = payload.relatedExerciseId == null ? undefined : exerciseName == null ? `Exercise id: ${payload.relatedExerciseId}` : `Exercise: ${exerciseName} (id ${payload.relatedExerciseId})`
  return block([
    'Preview — nothing has been saved.',
    `Symptom ${payload.occurredOn}, ${payload.bodyRegion}, severity ${payload.severity}`,
    labelled('Description', payload.description),
    labelled('Issue id', payload.issueId),
    labelled('Session id', payload.relatedSessionId),
    exercise,
    labelled('Exercise (free text)', payload.customExerciseName),
    `Entry id: ${payload.id}`,
    'This health record will be stored, encrypted, in your Reprise symptom diary, and your phone shows it after its next sync.',
    exerciseName !== undefined
      ? `To save, call log_symptom again with the same arguments, but exerciseId: "${payload.relatedExerciseId}" in place of exerciseName, plus dryRun: false, id: "${payload.id}"`
      : `To save, call log_symptom again with the same arguments plus dryRun: false, id: "${payload.id}"`,
  ])
}

/**
 * Registers `log_symptom` (`symptoms:write`). An exercise name resolves to exactly one id or
 * returns candidates and sends nothing; the confirm sends one `POST`, never retried.
 */
export function registerLogSymptom(server: McpServer, client: RepriseClient, hasExercisesRead: boolean, now: () => number = Date.now): void {
  server.registerTool(
    'log_symptom',
    { title: 'Log symptom', annotations: CREATE_TOOL, description: DESCRIPTION, inputSchema: symptomLogSchema(hasExercisesRead) },
    async (args: SymptomLogArgs) => {
      try {
        let exerciseId = args.exerciseId
        let exerciseName: string | undefined
        if (args.exerciseName !== undefined) {
          const found = await lookup(() => resolveExerciseName(client, args.exerciseName ?? ''), 'exercises:read')
          if (found.kind === 'choose') return textResult(found.text)
          exerciseId = found.id
          exerciseName = found.name
        }
        const payload = composePayload(args, args.id ?? uuidv7(now), exerciseId)
        if (args.dryRun) return textResult(preview(payload, exerciseName))
        const saved = await client.post<Schemas['SymptomEntryResponse']>('/symptoms', payload)
        return textResult(block(['Saved.', formatSymptomEntry(saved, new Map()), saved.version == null ? undefined : `Version ${saved.version}.`, 'The Reprise app shows this after its next sync.']))
      } catch (err) {
        if (err instanceof ResolveFailure) return toolError(err.cause, err.scope)
        return toolError(err, SCOPE)
      }
    },
  )
}
