import { describe, expect, it } from 'vitest'
import { ConfigError } from '../config.js'
import { loadHttpConfig } from './config.js'

const BASE: NodeJS.ProcessEnv = {
  MCP_API_BASE_URL: 'http://api:8080/api/v1',
  MCP_PUBLIC_URL: 'https://app.reprise.fyi/mcp',
  MCP_AUTHORIZATION_SERVER: 'https://app.reprise.fyi',
}

describe('loadHttpConfig', () => {
  it('should_acceptAnInternalSingleLabelHttpBase_when_inHttpMode', () => {
    // given / when
    const config = loadHttpConfig(BASE)
    // then
    expect(config.baseUrl.href).toBe('http://api:8080/api/v1')
    expect(config.publicUrl.href).toBe('https://app.reprise.fyi/mcp')
    expect(config.port).toBe(8090)
  })

  it('should_refuseAPublicHttpBase_when_theHostHasADot', () => {
    expect(() => loadHttpConfig({ ...BASE, MCP_API_BASE_URL: 'http://api.example.com/api/v1' })).toThrow(ConfigError)
  })

  it('should_refuseTheToken_when_REPRISE_API_TOKENIsSet', () => {
    // given: a hosted server must hold no token of its own
    expect(() => loadHttpConfig({ ...BASE, REPRISE_API_TOKEN: 'rpr_live_abc' })).toThrow(/REPRISE_API_TOKEN/)
  })

  it.each([
    ['missing', undefined],
    ['not https', 'http://app.reprise.fyi/mcp'],
    ['root path', 'https://app.reprise.fyi/'],
    ['credentials', 'https://u:p@app.reprise.fyi/mcp'],
    ['query', 'https://app.reprise.fyi/mcp?x=1'],
    ['fragment', 'https://app.reprise.fyi/mcp#x'],
    ['not a URL', 'reprise-app'],
  ])('should_refuseMCP_PUBLIC_URL_when_%s', (_label, value) => {
    const env = { ...BASE, MCP_PUBLIC_URL: value }
    expect(() => loadHttpConfig(env)).toThrow(/MCP_PUBLIC_URL/)
  })

  it.each([['0'], ['65536'], ['80.5'], ['abc']])('should_refuseMCP_HTTP_PORT_when_%s', (port) => {
    expect(() => loadHttpConfig({ ...BASE, MCP_HTTP_PORT: port })).toThrow(/MCP_HTTP_PORT/)
  })

  it('should_readThePort_when_MCP_HTTP_PORTIsValid', () => {
    expect(loadHttpConfig({ ...BASE, MCP_HTTP_PORT: '9000' }).port).toBe(9000)
  })

  it('should_neverPutAValueInTheMessage_when_refusing', () => {
    // given
    const secret = 'https://u:hunter2@app.reprise.fyi/mcp'
    // when
    let message = ''
    try {
      loadHttpConfig({ ...BASE, MCP_PUBLIC_URL: secret })
    } catch (error) {
      message = (error as Error).message
    }
    // then
    expect(message).toContain('MCP_PUBLIC_URL')
    expect(message).not.toContain('hunter2')
  })

  it('should_useTheOrigin_when_theAuthorizationServerHasATrailingSlash', () => {
    expect(loadHttpConfig({ ...BASE, MCP_AUTHORIZATION_SERVER: 'https://app.reprise.fyi/' }).authorizationServer.origin).toBe(
      'https://app.reprise.fyi',
    )
  })

  it.each([
    ['missing', undefined],
    ['not https', 'http://app.reprise.fyi'],
    ['a path', 'https://app.reprise.fyi/x'],
    ['credentials', 'https://u:p@app.reprise.fyi'],
    ['query', 'https://app.reprise.fyi/?x=1'],
    ['fragment', 'https://app.reprise.fyi/#x'],
    ['not a URL', 'reprise-app'],
  ])('should_refuseMCP_AUTHORIZATION_SERVER_when_%s', (_label, value) => {
    expect(() => loadHttpConfig({ ...BASE, MCP_AUTHORIZATION_SERVER: value })).toThrow(/MCP_AUTHORIZATION_SERVER/)
  })
})
