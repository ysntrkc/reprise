import type { CallToolResult, McpServer } from '@modelcontextprotocol/server'
import * as z from 'zod/v4'
import type { components } from '../api/types.js'
import type { RepriseClient } from '../client/RepriseClient.js'
import { ApiError, toolError } from '../client/errors.js'
import { errorResult, textResult } from './results.js'
import { CHANGE_TOOL } from './annotations.js'

type Schemas = components['schemas']

/**
 * The confirm rule for tools that change an existing session or routine (spec §3): a preview reads the
 * record and names its version; the confirm sends exactly that version as If-Match, so only the
 * previewed version can be written. Most confirms send with no read in between;
 * `update_routine` reads at confirm because PUT needs the whole list, and refuses any read at a
 * different version (spec §4.5), so nothing the user did not see can be written.
 */
export const EXPECTED_VERSION_MESSAGE = 'expectedVersion is required when dryRun is false; take it from the preview.'
export const NO_VERSION_TEXT = 'The server did not report a version for this session, so it cannot be changed safely; nothing was written.'
export const NO_ROUTINE_VERSION_TEXT = 'The server did not report a version for this routine, so it cannot be changed safely; nothing was written.'
const STALE_LEAD = 'The session changed since it was previewed; nothing was written.'
const ROUTINE_LEAD = 'The routine changed since it was previewed; nothing was written.'
const PREVIEW_AGAIN = 'Preview again before confirming.'

export const expectedVersionField = z
  .number()
  .int()
  .min(0)
  .optional()
  .describe('The version the preview showed. Required when dryRun is false.')

export const requireExpectedVersion = (a: { dryRun: boolean; expectedVersion?: number | undefined }): boolean =>
  a.dryRun || a.expectedVersion != null

/** The handler-side twin of the schema refine: a confirm with no version sends nothing at all. */
export function missingVersion(a: { dryRun: boolean; expectedVersion?: number | undefined }): CallToolResult | undefined {
  return requireExpectedVersion(a) ? undefined : errorResult(EXPECTED_VERSION_MESSAGE)
}

export function confirmCall(tool: string, verb: string, version: number): string {
  return `To ${verb} it, call ${tool} again with the same arguments plus dryRun: false and expectedVersion: ${String(version)}`
}

export const isVersionConflict = (err: unknown): boolean =>
  err instanceof ApiError && err.status === 409 && err.code === 'VERSION_CONFLICT'

const versionText = (version: number | null | undefined): string => (version == null ? 'unknown' : String(version))

/** What a stale record is now, by version alone (routines, exercises). */
export const versionNow = (r: { version?: number | null | undefined }): string => `It is now version ${versionText(r.version)}.`

const sessionNow = (s: { status?: string | null | undefined; version?: number | null | undefined }): string =>
  `It is now ${s.status ?? 'in an unknown status'}, version ${versionText(s.version)}.`

/** The stale text for a session whose current status and version are known. */
export function sessionStale(s: { status?: string | null | undefined; version?: number | null | undefined }): CallToolResult {
  return errorResult(`${STALE_LEAD} ${sessionNow(s)} ${PREVIEW_AGAIN}`)
}

/** The stale text for a routine whose version is known (the confirm-time read, or the diagnostic one). */
export function routineStale(version: number | undefined): CallToolResult {
  return errorResult(`${ROUTINE_LEAD} ${versionNow({ version })} ${PREVIEW_AGAIN}`)
}

/** One diagnostic read after a stale confirm; never a retry, and never a new version to write with. */
export async function staleResult<R>(client: RepriseClient, path: string, lead: string, now: (row: R) => string): Promise<CallToolResult> {
  try {
    return errorResult(`${lead} ${now(await client.get<R>(path))} ${PREVIEW_AGAIN}`)
  } catch {
    // The lead alone: the read was diagnostic, and its failure changes nothing about the write.
    return errorResult(`${lead} ${PREVIEW_AGAIN}`)
  }
}

export const staleVersionResult = (client: RepriseClient, sessionId: string): Promise<CallToolResult> =>
  staleResult<Schemas['WorkoutSessionResponse']>(client, `/workout-sessions/${encodeURIComponent(sessionId)}`, STALE_LEAD, sessionNow)

export const staleRoutineResult = (client: RepriseClient, routineId: string): Promise<CallToolResult> =>
  staleResult<Schemas['RoutineDetailResponse']>(client, `/routines/${encodeURIComponent(routineId)}`, ROUTINE_LEAD, versionNow)

type VersionedArgs = { dryRun: boolean; expectedVersion?: number | undefined }

/** What one versioned delete tool supplies; the lifecycle around it is `registerVersionedDelete`'s. */
export interface VersionedDelete<A extends VersionedArgs, R> {
  readonly name: string
  readonly title: string
  readonly description: string
  readonly inputSchema: z.ZodType<A, unknown>
  /** The record in the result texts, e.g. "session". */
  readonly noun: string
  /** The REST collection, e.g. "/workout-sessions"; the record is `collection/{id}`. */
  readonly collection: string
  readonly scope: string
  readonly readScope: string
  readonly id: (args: A) => string
  readonly preview: (row: R) => CallToolResult
  readonly stale: (client: RepriseClient, id: string) => Promise<CallToolResult>
  /** A tool-specific refusal, judged before the shared conflict, 404 and failure handling. */
  readonly refusal?: (err: unknown) => CallToolResult | undefined
}

/**
 * Registers a delete tool. A preview reads the record and shows the tool's preview; the confirm sends
 * exactly one DELETE with expectedVersion as If-Match, never retried. A stale version makes one
 * diagnostic read; a 404 says this call deleted nothing.
 */
export function registerVersionedDelete<A extends VersionedArgs, R>(server: McpServer, client: RepriseClient, spec: VersionedDelete<A, R>): void {
  server.registerTool(spec.name, { title: spec.title, annotations: CHANGE_TOOL, description: spec.description, inputSchema: spec.inputSchema }, async (args: A) => {
    const refused = missingVersion(args)
    if (refused != null) return refused
    const id = spec.id(args)
    const path = `${spec.collection}/${encodeURIComponent(id)}`
    if (args.dryRun) {
      let row: R
      try {
        row = await client.get<R>(path)
      } catch (err) {
        return toolError(err, spec.readScope)
      }
      return spec.preview(row)
    }
    try {
      await client.delete(path, { ifMatch: args.expectedVersion })
      return textResult(`Deleted ${spec.noun} ${id}. The Reprise app removes it after its next sync.`)
    } catch (err) {
      const refusal = spec.refusal?.(err)
      if (refusal != null) return refusal
      if (isVersionConflict(err)) return await spec.stale(client, id)
      if (err instanceof ApiError && err.status === 404) {
        return errorResult(`Not found, or not visible to this account. This call deleted nothing; if an earlier confirm timed out, the ${spec.noun} may already be gone.`)
      }
      return toolError(err, spec.scope)
    }
  })
}
