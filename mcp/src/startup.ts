import * as z from 'zod/v4'
import { ApiError } from './client/errors.js'
import { RepriseClient } from './client/RepriseClient.js'
import { ConfigError, loadConfig } from './config.js'

const currentTokenSchema = z.object({
  id: z.string(),
  name: z.string(),
  tokenPrefix: z.string().catch(''),
  scopes: z.array(z.string()),
  expiresAt: z.string().nullable().default(null),
  /** Whether the server accepts token writes now; absent (an older API) means true. */
  writeToolsEnabled: z.boolean().default(true),
})

export type CurrentToken = z.infer<typeof currentTokenSchema>

/**
 * Exit codes: 0 success; 1 unexpected failure (including connect); 2 invalid configuration;
 * 3 token rejected or other HTTP failure; 4 network failure; 5 redirect refused;
 * 6 malformed discovery response.
 */
export const EXIT = { OK: 0, UNEXPECTED: 1, CONFIG: 2, HTTP: 3, NETWORK: 4, REDIRECT: 5, MALFORMED: 6 } as const

type Stderr = Pick<NodeJS.WritableStream, 'write'>
type Connect = (scopes: ReadonlySet<string>, client: RepriseClient) => Promise<void>

interface Failure {
  code: number
  message: string
}

/** Removes the token (and anything shaped like one) and collapses the text to a single line. */
export function redact(text: string, token: string | undefined): string {
  let out = text
  if (token != null && token !== '') out = out.split(token).join('[redacted]')
  out = out.replace(/rpr_live_[A-Za-z0-9_-]+/g, '[redacted]')
  return out.replace(/\s+/g, ' ').trim()
}

export function parseCurrentToken(body: unknown): CurrentToken | undefined {
  const parsed = currentTokenSchema.safeParse(body)
  return parsed.success ? parsed.data : undefined
}

/**
 * The scopes the server is built from: a `:write` scope is dropped while the operator's write
 * switch is off, so no tool or prompt is listed that could only answer 403 (spec R6). The API still
 * enforces the switch on every call.
 */
export function effectiveScopes(current: CurrentToken): Set<string> {
  return new Set(current.writeToolsEnabled ? current.scopes : current.scopes.filter((s) => !s.endsWith(':write')))
}

const MALFORMED: Failure = {
  code: EXIT.MALFORMED,
  message: 'Startup failed: unexpected response from /api-tokens/current.',
}

function classify(error: unknown): Failure {
  if (error instanceof ConfigError) return { code: EXIT.CONFIG, message: `Invalid configuration: ${error.message}` }
  if (error instanceof ApiError) {
    switch (error.kind) {
      case 'network':
        return {
          code: EXIT.NETWORK,
          message: 'Startup failed: the request may not have reached the Reprise API. Check your network connection and MCP_API_BASE_URL.',
        }
      case 'redirect':
        return {
          code: EXIT.REDIRECT,
          message: 'Startup failed: the API answered with a redirect, which is refused. Check MCP_API_BASE_URL.',
        }
      case 'malformed':
        return MALFORMED
      case 'http':
        if (error.status === 401) {
          return {
            code: EXIT.HTTP,
            message: 'Startup failed: the API token is invalid, revoked or expired. Create a new token in Reprise Settings.',
          }
        }
        return { code: EXIT.HTTP, message: `Startup failed: the Reprise API answered with status ${String(error.status ?? 0)}.` }
    }
  }
  const detail = error instanceof Error ? error.message : 'unknown error'
  return { code: EXIT.UNEXPECTED, message: `Startup failed: ${detail}` }
}

/** Validates config, discovers the token's scopes once, then hands off to `connect`. Never touches `process`. */
export async function start(
  env: NodeJS.ProcessEnv,
  fetchImpl: typeof fetch,
  stderr: Stderr,
  connect: Connect,
): Promise<number> {
  const rawToken = env['REPRISE_API_TOKEN']
  try {
    const config = loadConfig(env)
    const client = new RepriseClient(config.baseUrl, config.token, fetchImpl)
    const current = parseCurrentToken(await client.get<unknown>('/api-tokens/current'))
    if (current === undefined) throw new ApiError({ kind: 'malformed' })
    await connect(effectiveScopes(current), client)
    return EXIT.OK
  } catch (error) {
    const failure = classify(error)
    stderr.write(`${redact(failure.message, rawToken)}\n`)
    return failure.code
  }
}
