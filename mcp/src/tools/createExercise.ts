import type { McpServer } from '@modelcontextprotocol/server'
import type { components } from '../api/types.js'
import type { RepriseClient } from '../client/RepriseClient.js'
import { toolError } from '../client/errors.js'
import { block, labelled, list } from '../format/text.js'
import { uuidv7 } from '../uuidv7.js'
import { exerciseCreateSchema, type ExerciseCreateArgs } from './exerciseSchemas.js'
import { fold, ResolveFailure } from './resolve.js'
import { textResult } from './results.js'
import { CREATE_TOOL } from './annotations.js'

type Schemas = components['schemas']
type Payload = Schemas['CreateExerciseRequest']

const SCOPE = 'exercises:write'
const SEARCH_PAGE = 50

const DESCRIPTION =
  "Creates one of the user's own exercises, for one the catalogue does not have; it can then be used by id in sessions and routines. " +
  'Previews by default: nothing is saved until you call again with dryRun: false and the id from the preview. ' +
  'Search first when you can (search_exercises): the catalogue may already have it.'

/** The one composer behind preview and write: the exact `POST /exercises` body. */
function composePayload(args: ExerciseCreateArgs, id: string): Payload {
  return {
    id,
    name: args.name,
    defaultKind: args.defaultKind,
    equipment: args.equipment,
    category: args.category,
    primaryMuscles: args.primaryMuscles,
    secondaryMuscles: args.secondaryMuscles,
    instructions: args.instructions,
  }
}

/**
 * One search page, compared the way the resolver compares (trim, lower case), never the server's
 * fuller fold (spec R3). A warning only: the database decides. A failed search fails the preview.
 */
async function collisionWarning(client: RepriseClient, name: string): Promise<string | undefined> {
  let page: Schemas['CursorPageExerciseResponse']
  try {
    page = await client.get<Schemas['CursorPageExerciseResponse']>('/exercises', { q: name, limit: SEARCH_PAGE })
  } catch (err) {
    throw new ResolveFailure(err, 'exercises:read')
  }
  const exact = (page.items ?? []).filter((e) => fold(e.name) === fold(name))
  const lines = exact.map((e) =>
    e.source === 'USER'
      ? `You already have an exercise named ${e.name ?? name} (id ${e.id ?? 'unknown'}); saving will be refused as a duplicate. Use that id instead.`
      : `The catalogue already has ${e.name ?? name} (id ${e.id ?? 'unknown'}). Saving is allowed, but a later lookup by this name will ask which one you mean; prefer the catalogue id unless the user wants their own.`,
  )
  if (exact.length === 0 && page.hasMore === true) lines.push(`Only the first ${String(SEARCH_PAGE)} matches were checked.`)
  return lines.length === 0 ? undefined : block(lines)
}

function preview(payload: Payload, warning: string | undefined): string {
  return block([
    'Preview — nothing has been saved.',
    `Exercise: ${payload.name} (${payload.defaultKind ?? 'STRENGTH'})`,
    labelled('Equipment', payload.equipment),
    labelled('Category', payload.category),
    labelled('Primary muscles', list(payload.primaryMuscles)),
    labelled('Secondary muscles', list(payload.secondaryMuscles)),
    payload.instructions === undefined ? undefined : `Instructions:\n${payload.instructions.map((s, i) => `${String(i + 1)}. ${s}`).join('\n')}`,
    `Exercise id: ${payload.id ?? ''}`,
    warning,
    'It will be one of your own exercises, usable by id in sessions and routines; your phone shows it after its next sync.',
    `To save, call create_custom_exercise again with the same arguments plus dryRun: false, id: "${payload.id ?? ''}"`,
  ])
}

/**
 * Registers `create_custom_exercise` (`exercises:write`). With `exercises:read` the preview warns of
 * a name the user or the catalogue already has; the confirm sends one `POST`, never retried.
 */
export function registerCreateCustomExercise(server: McpServer, client: RepriseClient, hasExercisesRead: boolean, now: () => number = Date.now): void {
  server.registerTool(
    'create_custom_exercise',
    { title: 'Create custom exercise', annotations: CREATE_TOOL, description: DESCRIPTION, inputSchema: exerciseCreateSchema },
    async (args: ExerciseCreateArgs) => {
      try {
        const payload = composePayload(args, args.id ?? uuidv7(now))
        if (args.dryRun) {
          const warning = hasExercisesRead ? await collisionWarning(client, args.name) : undefined
          return textResult(preview(payload, warning))
        }
        const saved = await client.post<Schemas['ExerciseDetailResponse']>('/exercises', payload)
        return textResult(
          block([
            'Saved.',
            `${saved.name ?? 'Unnamed exercise'} (id ${saved.id ?? 'unknown'}), ${saved.defaultKind ?? 'STRENGTH'}`,
            labelled('Equipment', saved.equipment),
            saved.version == null ? undefined : `Version ${String(saved.version)}.`,
            'The Reprise app shows this after its next sync.',
          ]),
        )
      } catch (err) {
        if (err instanceof ResolveFailure) return toolError(err.cause, err.scope)
        return toolError(err, SCOPE)
      }
    },
  )
}
