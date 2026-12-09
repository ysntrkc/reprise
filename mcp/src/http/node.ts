import { createServer, type IncomingMessage, type Server, type ServerResponse } from 'node:http'
import { Readable } from 'node:stream'

type Handler = (request: Request) => Promise<Response>

/** The URL comes from `Host` so the handler can check it; Caddy passes the client's `Host` through. */
export function toWebRequest(req: IncomingMessage): Request {
  const target = req.url ?? '/'
  // origin-form only: `//host/path`, `http://host/path` and `*` would let the target override Host
  if (!/^\/(?!\/)/.test(target)) throw new Error('Unsupported request target.')
  const url = new URL(target, `http://${req.headers.host ?? 'localhost'}`)
  if (url.username !== '' || url.password !== '') throw new Error('Credentials in Host.')
  const headers = new Headers()
  for (const [name, value] of Object.entries(req.headers)) {
    if (value === undefined) continue
    if (Array.isArray(value)) for (const v of value) headers.append(name, v)
    else headers.set(name, value)
  }
  const method = req.method ?? 'GET'
  const hasBody = method !== 'GET' && method !== 'HEAD'
  // `duplex` is missing from the DOM RequestInit type, so the body branch carries the one cast
  const body = hasBody ? ({ body: Readable.toWeb(req), duplex: 'half' } as RequestInit) : {}
  return new Request(url, { method, headers, ...body })
}

export async function writeResponse(res: ServerResponse, response: Response): Promise<void> {
  res.statusCode = response.status
  response.headers.forEach((value, name) => res.setHeader(name, value))
  if (response.body === null) {
    res.end()
    return
  }
  for await (const chunk of response.body) res.write(chunk)
  res.end()
}

async function serve(handler: Handler, req: IncomingMessage, res: ServerResponse): Promise<void> {
  let request: Request
  try {
    request = toWebRequest(req)
  } catch {
    res.statusCode = 400
    res.end('Bad request.')
    return
  }
  let response: Response
  try {
    response = await handler(request)
  } catch {
    response = new Response('Internal error.', { status: 500 })
  }
  await writeResponse(res, response).catch(() => res.destroy())
}

/** Slow clients are cut off: 10 s for headers, 30 s for the whole request. */
export function createNodeServer(handler: Handler): Server {
  const server = createServer((req, res) => {
    void serve(handler, req, res)
  })
  server.headersTimeout = 10_000
  server.requestTimeout = 30_000
  return server
}
