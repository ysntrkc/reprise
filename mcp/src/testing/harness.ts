import { vi } from 'vitest'
import { Client } from '@modelcontextprotocol/client'
import { InMemoryTransport, McpServer } from '@modelcontextprotocol/server'
import { RepriseClient } from '../client/RepriseClient.js'

export interface RecordedPost {
  readonly url: string
  readonly method: string
  readonly headers: Readonly<Record<string, string>>
  /** The request body parsed as JSON; `undefined` when there was none. */
  readonly body: unknown
}

const EMPTY_PAGE = () => new Response(JSON.stringify({ items: [], hasMore: false }), { status: 200 })

/**
 * Links a real `RepriseClient` over a fake fetch to an in-memory MCP server and client. `respond`
 * receives the URL and the request init; `posts()` returns every non-GET call with its headers
 * (lower-cased names) and parsed JSON body, in order.
 */
export async function setup(
  register: (server: McpServer, api: RepriseClient) => void,
  respond: (url: string, init?: RequestInit) => Response = EMPTY_PAGE,
) {
  const fetchFn = vi.fn<(url: string, init?: RequestInit) => Promise<Response>>((url, init) => Promise.resolve(respond(url, init)))
  const api = new RepriseClient(new URL('http://localhost:8080/api/v1'), 'tok', (url, init) =>
    fetchFn(url instanceof Request ? url.url : url.toString(), init),
  )
  const server = new McpServer({ name: 'test', version: '0.0.0' })
  register(server, api)
  const [a, b] = InMemoryTransport.createLinkedPair()
  const client = new Client({ name: 'c', version: '0.0.0' })
  await Promise.all([server.connect(a), client.connect(b)])
  const requested = () => fetchFn.mock.calls.map((c) => c[0])
  const posts = (): RecordedPost[] =>
    fetchFn.mock.calls
      .filter(([, init]) => init?.method !== undefined && init.method !== 'GET')
      .map(([url, init]) => ({
        url,
        method: init?.method ?? '',
        headers: Object.fromEntries([...new Headers(init?.headers).entries()]),
        body: typeof init?.body === 'string' ? (JSON.parse(init.body) as unknown) : undefined,
      }))
  return { client, fetchFn, requested, posts }
}

export function textOf(result: unknown): string {
  const content = (result as { content: { type: string; text: string }[] }).content
  return content[0]?.text ?? ''
}

/** True when the call failed either as an `isError` result or as a thrown protocol error. */
export async function rejected(client: Client, name: string, args: Record<string, unknown>): Promise<boolean> {
  try {
    const r = await client.callTool({ name, arguments: args })
    return r.isError === true
  } catch {
    return true
  }
}

/**
 * Registers a tool against a stub server that only captures its handler, so a test can call the
 * handler with arguments the SDK's schema would have refused. `fetchFn` records any network use.
 */
export function stubHandler(register: (server: McpServer, api: RepriseClient) => void) {
  let handler: ((args: unknown) => Promise<unknown>) | undefined
  const fetchFn = vi.fn()
  const stub = { registerTool: (_n: string, _c: unknown, h: (args: unknown) => Promise<unknown>) => { handler = h } } as unknown as McpServer
  register(stub, new RepriseClient(new URL('http://localhost:8080/api/v1'), 'tok', fetchFn))
  return { handler: handler as (args: unknown) => Promise<unknown>, fetchFn }
}
