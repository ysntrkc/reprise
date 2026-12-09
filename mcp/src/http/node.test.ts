import { afterEach, describe, expect, it } from 'vitest'
import type { AddressInfo } from 'node:net'
import type { IncomingMessage, Server } from 'node:http'
import { createNodeServer, toWebRequest } from './node.js'

let server: Server | undefined

afterEach(async () => {
  await new Promise<void>((resolve) => (server ? server.close(() => resolve()) : resolve()))
  server = undefined
})

async function listen(handler: (r: Request) => Promise<Response>): Promise<string> {
  server = createNodeServer(handler)
  await new Promise<void>((resolve) => server?.listen(0, '127.0.0.1', resolve))
  return `http://127.0.0.1:${String((server.address() as AddressInfo).port)}`
}

function fakeRequest(headers: Record<string, string | string[]>, method = 'GET', url = '/mcp?a=1'): IncomingMessage {
  return { headers, method, url } as unknown as IncomingMessage
}

describe('toWebRequest', () => {
  it('should_buildTheUrlFromTheHostHeader_when_hostIsSet', () => {
    // given: a request carrying the public hostname
    const req = fakeRequest({ host: 'app.reprise.fyi' })
    // when
    const request = toWebRequest(req)
    // then: the handler's Host check reads this hostname from request.url
    expect(new URL(request.url).hostname).toBe('app.reprise.fyi')
    expect(new URL(request.url).pathname).toBe('/mcp')
    expect(new URL(request.url).search).toBe('?a=1')
  })

  it('should_throw_when_theHostCannotFormAUrl', () => {
    // given / when / then
    expect(() => toWebRequest(fakeRequest({ host: 'bad host' }))).toThrow()
  })

  it('should_appendRepeatedHeaders_when_aHeaderArrivesAsAnArray', () => {
    // given
    const req = fakeRequest({ host: 'h.example', 'x-multi': ['a', 'b'] })
    // when
    const request = toWebRequest(req)
    // then
    expect(request.headers.get('x-multi')).toBe('a, b')
  })

  it('should_fallBackToLocalhost_when_noHostHeaderIsPresent', () => {
    // given / when
    const request = toWebRequest(fakeRequest({}))
    // then
    expect(new URL(request.url).hostname).toBe('localhost')
  })
})

describe('createNodeServer', () => {
  it('should_passMethodHeadersAndBody_when_aRequestArrives', async () => {
    // given: a handler that echoes what it saw (Node's fetch drops a custom host header)
    const base = await listen(async (r) =>
      new Response(JSON.stringify({ method: r.method, url: r.url, auth: r.headers.get('authorization'), body: await r.text() }), {
        status: 201,
        headers: { 'x-echo': 'yes' },
      }),
    )
    // when
    const response = await fetch(`${base}/mcp?a=1`, { method: 'POST', headers: { authorization: 'Bearer t' }, body: '{"x":1}' })
    // then
    expect(response.status).toBe(201)
    expect(response.headers.get('x-echo')).toBe('yes')
    const seen = (await response.json()) as { method: string; url: string; auth: string; body: string }
    expect(seen.method).toBe('POST')
    expect(new URL(seen.url).pathname).toBe('/mcp')
    expect(new URL(seen.url).search).toBe('?a=1')
    expect(seen.auth).toBe('Bearer t')
    expect(seen.body).toBe('{"x":1}')
  })

  it('should_streamABodylessResponse_when_theHandlerReturnsNoBody', async () => {
    // given
    const base = await listen(() => Promise.resolve(new Response(null, { status: 204 })))
    // when
    const response = await fetch(`${base}/x`)
    // then
    expect(response.status).toBe(204)
  })

  it('should_answer500_when_theHandlerThrows', async () => {
    // given
    const base = await listen(() => Promise.reject(new Error('boom')))
    // when / then
    expect((await fetch(`${base}/mcp`)).status).toBe(500)
  })

  it('should_answer400_when_theHostCannotFormAUrl', async () => {
    // given: a raw request with an unusable Host
    const base = await listen(() => Promise.resolve(new Response('ok')))
    const { port } = new URL(base)
    const { request } = await import('node:http')
    // when
    const status = await new Promise<number>((resolve, reject) => {
      const req = request({ host: '127.0.0.1', port, path: '/mcp', headers: { host: 'bad host' } }, (res) => {
        res.resume()
        resolve(res.statusCode ?? 0)
      })
      req.on('error', reject)
      req.end()
    })
    // then
    expect(status).toBe(400)
  })

  async function rawStatus(path: string, host: string, handler: (r: Request) => Promise<Response>): Promise<number> {
    const base = await listen(handler)
    const { port } = new URL(base)
    const { request } = await import('node:http')
    return new Promise<number>((resolve, reject) => {
      const req = request({ host: '127.0.0.1', port, path, headers: { host } }, (res) => {
        res.resume()
        resolve(res.statusCode ?? 0)
      })
      req.on('error', reject)
      req.end()
    })
  }

  it('should_answer400_and_skipTheHandler_when_theTargetIsAbsoluteForm', async () => {
    // given
    let called = false
    // when
    const status = await rawStatus('http://evil.example/mcp', 'evil.example', () => {
      called = true
      return Promise.resolve(new Response('ok'))
    })
    // then
    expect(status).toBe(400)
    expect(called).toBe(false)
  })

  it.each(['//evil.example/mcp', '*'])('should_answer400_when_theTargetIs_%s', async (path) => {
    // given / when
    const status = await rawStatus(path, 'app.reprise.fyi', () => Promise.resolve(new Response('ok')))
    // then
    expect(status).toBe(400)
  })

  it('should_answer400_when_theHostCarriesCredentials', async () => {
    // given / when
    const status = await rawStatus('/mcp', 'user:pw@evil.example', () => Promise.resolve(new Response('ok')))
    // then
    expect(status).toBe(400)
  })

  it('should_reachTheHandlerWithTheHostname_when_theTargetIsOriginForm', async () => {
    // given
    let seen = ''
    // when
    const status = await rawStatus('/mcp', 'app.reprise.fyi', (request) => {
      seen = new URL(request.url).hostname
      return Promise.resolve(new Response('ok'))
    })
    // then
    expect(status).toBe(200)
    expect(seen).toBe('app.reprise.fyi')
  })

  it('should_cutOffSlowClients_when_headersOrBodiesStall', () => {
    // given / when: Review Focus 5
    server = createNodeServer(() => Promise.resolve(new Response('ok')))
    // then
    expect(server.headersTimeout).toBe(10_000)
    expect(server.requestTimeout).toBe(30_000)
  })
})
