import { afterEach, beforeEach, describe, expect, it, vi, type MockInstance } from 'vitest'
import { ApiError } from './client/errors.js'
import type { RepriseClient } from './client/RepriseClient.js'
import { effectiveScopes, parseCurrentToken, redact, start, type CurrentToken } from './startup.js'

type Connect = (scopes: ReadonlySet<string>, client: RepriseClient) => Promise<void>

const TOKEN = 'rpr_live_abcdef123456'
const ENV: NodeJS.ProcessEnv = { REPRISE_API_TOKEN: TOKEN, MCP_API_BASE_URL: 'https://reprise.example.com/api/v1' }

let stdout: MockInstance

beforeEach(() => {
  stdout = vi.spyOn(process.stdout, 'write').mockImplementation(() => true)
})
afterEach(() => {
  stdout.mockRestore()
})

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'content-type': 'application/json' } })
}

function setup(fetchImpl: () => Promise<Response>) {
  const fetchFn = vi.fn(fetchImpl)
  const stderr = { write: vi.fn() }
  const connect = vi.fn<Connect>(() => Promise.resolve())
  return { fetchFn, stderr, connect }
}

async function run(s: ReturnType<typeof setup>, env: NodeJS.ProcessEnv = ENV): Promise<number> {
  return await start(env, s.fetchFn, s.stderr, s.connect)
}

function expectSingleSafeLine(s: ReturnType<typeof setup>): string {
  expect(s.stderr.write).toHaveBeenCalledTimes(1)
  const line = String(s.stderr.write.mock.calls[0]?.[0])
  expect(line.endsWith('\n')).toBe(true)
  expect(line.trimEnd()).not.toContain('\n')
  expect(line).not.toContain(TOKEN)
  expect(s.connect).not.toHaveBeenCalled()
  expect(stdout).not.toHaveBeenCalled()
  return line
}

const OK = { id: 'i', name: 'n', tokenPrefix: 'rpr_live_ab', scopes: ['read:sessions', 'read:sessions', 'read:routines'], expiresAt: null }

describe('start', () => {
  it('should_discoverOnceBeforeConnectAndWriteNothingToStdout_when_startSucceeds', async () => {
    // Given
    const order: string[] = []
    const s = setup(() => {
      order.push('discover')
      return Promise.resolve(json(OK))
    })
    s.connect.mockImplementation(() => {
      order.push('connect')
      return Promise.resolve()
    })
    // When
    const code = await run(s)
    // Then
    expect(code).toBe(0)
    expect(order).toEqual(['discover', 'connect'])
    expect(s.stderr.write).not.toHaveBeenCalled()
    expect(stdout).not.toHaveBeenCalled()
  })

  it('should_connect_once_with_deduplicated_scopes_when_discovery_succeeds', async () => {
    // Given
    const s = setup(() => Promise.resolve(json(OK)))
    // When
    const code = await run(s)
    // Then
    expect(code).toBe(0)
    expect(s.fetchFn).toHaveBeenCalledTimes(1)
    expect(String(s.fetchFn.mock.calls[0])).toContain('/api/v1/api-tokens/current')
    expect(s.connect).toHaveBeenCalledTimes(1)
    const scopes = s.connect.mock.calls[0]?.[0] ?? new Set<string>()
    expect([...scopes].sort()).toEqual(['read:routines', 'read:sessions'])
    expect(s.stderr.write).not.toHaveBeenCalled()
    expect(stdout).not.toHaveBeenCalled()
  })

  it('should_accept_omitted_expires_at_when_api_drops_null_fields', async () => {
    // Given
    const body: Record<string, unknown> = { ...OK }
    delete body['expiresAt']
    const s = setup(() => Promise.resolve(json(body)))
    // When / Then
    expect(await run(s)).toBe(0)
  })

  it('should_connect_with_only_read_scopes_when_writeToolsEnabled_is_false', async () => {
    // Given
    const body = {
      id: 'i',
      name: 'n',
      tokenPrefix: 'rpr_live_ab',
      scopes: ['sessions:read', 'sessions:write'],
      expiresAt: null,
      writeToolsEnabled: false,
    }
    const s = setup(() => Promise.resolve(json(body)))
    // When
    const code = await run(s)
    // Then
    expect(code).toBe(0)
    expect(s.connect).toHaveBeenCalledTimes(1)
    const scopes = s.connect.mock.calls[0]?.[0] ?? new Set<string>()
    expect([...scopes]).toEqual(['sessions:read'])
  })

  it('should_fail_without_fetching_when_config_invalid', async () => {
    // Given
    const s = setup(() => Promise.resolve(json(OK)))
    // When
    const code = await run(s, { ...ENV, REPRISE_API_TOKEN: 'nope' })
    // Then
    expect(code).not.toBe(0)
    expect(s.fetchFn).not.toHaveBeenCalled()
    expect(expectSingleSafeLine(s)).toContain('REPRISE_API_TOKEN')
  })

  it('should_report_invalid_token_when_401', async () => {
    // Given
    const s = setup(() => Promise.resolve(json({ status: 401 }, 401)))
    // When
    const code = await run(s)
    // Then
    expect(code).not.toBe(0)
    expect(expectSingleSafeLine(s)).toMatch(/invalid, revoked or expired.*Reprise Settings/)
  })

  it('should_report_connectivity_when_network_fails', async () => {
    // Given
    const s = setup(() => Promise.reject(new Error(`boom ${TOKEN}`)))
    // When
    const code = await run(s)
    // Then
    expect(code).not.toBe(0)
    expect(expectSingleSafeLine(s)).toMatch(/may not have reached.*MCP_API_BASE_URL/)
  })

  it('should_report_refused_when_redirect', async () => {
    // Given
    const s = setup(() => Promise.resolve(new Response(null, { status: 302, headers: { location: 'https://evil.example' } })))
    // When
    const code = await run(s)
    // Then
    expect(code).not.toBe(0)
    expect(expectSingleSafeLine(s)).toMatch(/redirect.*refused.*MCP_API_BASE_URL/)
  })

  it.each([
    ['scopes missing', { id: 'i', name: 'n' }],
    ['scopes not array', { id: 'i', name: 'n', scopes: 'read' }],
    ['scope not string', { id: 'i', name: 'n', scopes: [1] }],
    ['id missing', { name: 'n', scopes: [] }],
    ['name not string', { id: 'i', name: 5, scopes: [] }],
    ['expiresAt not string', { id: 'i', name: 'n', scopes: [], expiresAt: 5 }],
    ['body not object', ['x']],
  ])('should_report_unexpected_response_when_discovery_%s', async (_name, body) => {
    // Given
    const s = setup(() => Promise.resolve(json(body)))
    // When
    const code = await run(s)
    // Then
    expect(code).not.toBe(0)
    expect(expectSingleSafeLine(s)).toContain('/api-tokens/current')
  })

  it('should_report_unexpected_response_when_body_is_not_json', async () => {
    // Given
    const s = setup(() => Promise.resolve(new Response('<html>', { status: 200 })))
    // When
    const code = await run(s)
    // Then
    expect(code).not.toBe(0)
    expect(expectSingleSafeLine(s)).toContain('/api-tokens/current')
  })

  it('should_fail_safely_when_connect_throws_a_non_error', async () => {
    // Given
    const s = setup(() => Promise.resolve(json(OK)))
    s.connect.mockRejectedValueOnce('nope')
    // When
    const code = await run(s)
    // Then
    expect(code).not.toBe(0)
    expect(s.stderr.write).toHaveBeenCalledTimes(1)
  })

  it('should_redact_token_when_connect_throws_message_containing_it', async () => {
    // Given
    const s = setup(() => Promise.resolve(json(OK)))
    s.connect.mockRejectedValueOnce(new Error(`transport died for ${TOKEN}\nsecond line`))
    // When
    const code = await run(s)
    // Then
    expect(code).not.toBe(0)
    expect(s.stderr.write).toHaveBeenCalledTimes(1)
    const line = String(s.stderr.write.mock.calls[0]?.[0])
    expect(line).not.toContain(TOKEN)
    expect(line.trimEnd()).not.toContain('\n')
    expect(stdout).not.toHaveBeenCalled()
  })

  it('should_give_distinct_codes_when_failure_classes_differ', async () => {
    // Given
    const codes = new Set<number>()
    const fetches: (() => Promise<Response>)[] = [
      () => Promise.resolve(json({}, 401)),
      () => Promise.reject(new Error('x')),
      () => Promise.resolve(new Response(null, { status: 302 })),
      () => Promise.resolve(json({})),
    ]
    // When
    for (const f of fetches) codes.add(await run(setup(f)))
    codes.add(await run(setup(() => Promise.resolve(json(OK))), {}))
    // Then
    expect(codes.size).toBe(5)
    expect(codes.has(0)).toBe(false)
  })
})

describe('redact', () => {
  it('should_replace_every_occurrence_of_token_when_present', () => {
    // Given
    const text = `a ${TOKEN} b ${TOKEN}`
    // When / Then
    expect(redact(text, TOKEN)).toBe('a [redacted] b [redacted]')
  })

  it('should_redact_any_rpr_live_pattern_when_token_unknown', () => {
    // Given / When / Then
    expect(redact('bad rpr_live_zzz999 here', undefined)).not.toContain('zzz999')
  })

  it('should_keep_text_when_no_token_present', () => {
    // Given / When / Then
    expect(redact('hello', TOKEN)).toBe('hello')
  })
})

it('should_expose_api_error_kind_when_wrapped', () => {
  // Given / When / Then
  expect(new ApiError({ kind: 'network' }).kind).toBe('network')
})

describe('parseCurrentToken', () => {
  it('should_defaultWriteToolsEnabledToTrue_when_absent', () => {
    const token = parseCurrentToken({ id: 'i', name: 'n', scopes: [] })
    expect(token?.writeToolsEnabled).toBe(true)
  })

  it('should_preserveWriteToolsEnabled_when_false', () => {
    const token = parseCurrentToken({ id: 'i', name: 'n', scopes: [], writeToolsEnabled: false })
    expect(token?.writeToolsEnabled).toBe(false)
  })

  it('should_returnUndefined_when_writeToolsEnabledIsString', () => {
    expect(parseCurrentToken({ id: 'i', name: 'n', scopes: [], writeToolsEnabled: 'false' })).toBeUndefined()
  })

  it('should_returnUndefined_when_writeToolsEnabledIsNull', () => {
    expect(parseCurrentToken({ id: 'i', name: 'n', scopes: [], writeToolsEnabled: null })).toBeUndefined()
  })
})

describe('effectiveScopes', () => {
  it('should_dropWriteScopes_when_writeToolsEnabledIsFalse', () => {
    const current: CurrentToken = {
      id: 'i',
      name: 'n',
      tokenPrefix: 'p',
      scopes: ['sessions:read', 'sessions:write', 'exercises:write'],
      expiresAt: null,
      writeToolsEnabled: false,
    }
    expect(effectiveScopes(current)).toEqual(new Set(['sessions:read']))
  })

  it('should_keepAllScopes_when_writeToolsEnabledIsTrue', () => {
    const current: CurrentToken = {
      id: 'i',
      name: 'n',
      tokenPrefix: 'p',
      scopes: ['sessions:read', 'sessions:write', 'exercises:write'],
      expiresAt: null,
      writeToolsEnabled: true,
    }
    expect(effectiveScopes(current)).toEqual(new Set(['sessions:read', 'sessions:write', 'exercises:write']))
  })
})
