import { describe, expect, it } from 'vitest'
import { ConfigError, envUrl, loadConfig, type UrlRule } from './config.js'

const TOKEN = 'rpr_live_abcdef123456'
const BASE = 'https://reprise.example.com/api/v1'

function env(overrides: Record<string, string | undefined> = {}): NodeJS.ProcessEnv {
  return { REPRISE_API_TOKEN: TOKEN, MCP_API_BASE_URL: BASE, ...overrides }
}

function failure(e: NodeJS.ProcessEnv): string {
  try {
    loadConfig(e)
  } catch (error) {
    expect(error).toBeInstanceOf(ConfigError)
    return (error as Error).message
  }
  throw new Error('expected loadConfig to throw')
}

describe('loadConfig', () => {
  it('should_return_token_and_base_url_when_config_is_valid', () => {
    // Given / When
    const config = loadConfig(env())
    // Then
    expect(config.token).toBe(TOKEN)
    expect(config.baseUrl.href).toBe(BASE)
  })

  it('should_accept_base_url_when_it_has_trailing_slashes', () => {
    // Given / When: RepriseClient strips them when it builds each request URL
    const config = loadConfig(env({ MCP_API_BASE_URL: `${BASE}//` }))
    // Then
    expect(config.baseUrl.href).toBe(`${BASE}//`)
  })

  it('should_not_append_api_suffix_when_base_url_lacks_it', () => {
    // Given / When
    const config = loadConfig(env({ MCP_API_BASE_URL: 'https://reprise.example.com' }))
    // Then
    expect(config.baseUrl.href).toBe('https://reprise.example.com/')
  })

  it.each(['http://localhost:8080/api/v1', 'http://127.0.0.1:8080/api/v1', 'http://[::1]:8080/api/v1'])(
    'should_allow_plain_http_when_host_is_loopback_%s',
    (url) => {
      // Given / When / Then
      expect(loadConfig(env({ MCP_API_BASE_URL: url })).baseUrl.protocol).toBe('http:')
    },
  )

  it('should_name_variable_when_token_missing', () => {
    // Given / When / Then
    expect(failure(env({ REPRISE_API_TOKEN: undefined }))).toContain('REPRISE_API_TOKEN')
  })

  it('should_name_variable_and_rule_without_echoing_token_when_prefix_wrong', () => {
    // Given
    const bad = 'wrong_secretvalue'
    // When
    const message = failure(env({ REPRISE_API_TOKEN: bad }))
    // Then
    expect(message).toContain('REPRISE_API_TOKEN')
    expect(message).toContain('rpr_live_')
    expect(message).not.toContain(bad)
  })

  it('should_name_variable_when_base_url_missing', () => {
    // Given / When / Then
    expect(failure(env({ MCP_API_BASE_URL: undefined }))).toContain('MCP_API_BASE_URL')
  })

  it.each([
    ['relative', '/api/v1'],
    ['not a url', 'reprise'],
    ['userinfo', 'https://user:pw@reprise.example.com/api/v1'],
    ['query', 'https://reprise.example.com/api/v1?x=1'],
    ['fragment', 'https://reprise.example.com/api/v1#frag'],
    ['plain http remote', 'http://reprise.example.com/api/v1'],
    ['other scheme', 'ftp://reprise.example.com/api/v1'],
  ])('should_reject_base_url_when_%s', (_name, url) => {
    // Given / When
    const message = failure(env({ MCP_API_BASE_URL: url }))
    // Then
    expect(message).toContain('MCP_API_BASE_URL')
    expect(message).not.toContain('pw@')
  })

  it('should_refuseASingleLabelHttpBase_when_inStdioMode', () => {
    // given: stdio keeps the loopback-only rule
    expect(() => loadConfig({ REPRISE_API_TOKEN: 'rpr_live_abc', MCP_API_BASE_URL: 'http://api:8080/api/v1' })).toThrow(ConfigError)
  })
})

describe('envUrl', () => {
  const RULE = { required: 'X_URL is required.', example: 'https://host/x' }

  function message(e: NodeJS.ProcessEnv, rule: UrlRule = RULE): string {
    try {
      envUrl(e, 'X_URL', rule)
    } catch (error) {
      expect(error).toBeInstanceOf(ConfigError)
      return (error as Error).message
    }
    throw new Error('expected envUrl to throw')
  }

  it('should_return_the_parsed_url_when_value_is_valid', () => {
    // Given / When
    const url = envUrl({ X_URL: 'http://localhost:8080/x' }, 'X_URL', RULE)
    // Then
    expect(url.href).toBe('http://localhost:8080/x')
  })

  it.each([['missing', undefined], ['empty', '']])('should_use_the_required_message_when_value_is_%s', (_name, value) => {
    // Given / When / Then
    expect(message({ X_URL: value })).toBe('X_URL is required.')
  })

  it('should_name_the_example_when_value_is_not_an_absolute_url', () => {
    // Given / When / Then
    expect(message({ X_URL: '/x' })).toBe('X_URL must be an absolute URL such as https://host/x.')
  })

  it('should_refuse_userinfo_before_query_when_both_are_present', () => {
    // Given / When / Then
    expect(message({ X_URL: 'https://u:p@host/x?q=1' })).toBe('X_URL must not contain credentials (userinfo).')
  })

  it.each([['query', 'https://host/x?q=1'], ['fragment', 'https://host/x#f']])('should_refuse_the_url_when_it_has_a_%s', (_name, value) => {
    // Given / When / Then
    expect(message({ X_URL: value })).toBe('X_URL must not contain a query string or fragment.')
  })

  it('should_leave_the_scheme_to_the_caller_when_https_is_not_required', () => {
    // Given / When / Then
    expect(envUrl({ X_URL: 'ftp://host/x' }, 'X_URL', RULE).protocol).toBe('ftp:')
  })

  it('should_refuse_plain_http_before_userinfo_when_https_is_required', () => {
    // Given / When / Then
    expect(message({ X_URL: 'http://u:p@host/x' }, { ...RULE, httpsOnly: true })).toBe('X_URL must use https.')
  })
})
