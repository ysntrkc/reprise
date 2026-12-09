import { describe, expect, it } from 'vitest'
import { bearerToken, challenge, hostAllowed, isJsonContentType, originAllowed, plain, tokenLabel } from './guards.js'

const PUBLIC = new URL('https://app.reprise.fyi/mcp')

describe('bearerToken', () => {
  it.each([
    ['Bearer rpr_live_abc-DEF_123', 'rpr_live_abc-DEF_123'],
    ['bearer   rpr_live_abc', 'rpr_live_abc'],
    ['Bearer rpr_oat_abc', 'rpr_oat_abc'],
  ])('should_returnTheToken_when_header_is_%s', (header, token) => {
    expect(bearerToken(header)).toBe(token)
  })

  it.each([[null], [''], ['Bearer'], ['Bearer sk_abc'], ['Basic cnByX2xpdmVfYWJj'], ['Bearer rpr_live_abc extra'], ['Bearer rpr_live_'], ['Bearer rpr_ort_abc']])(
    'should_returnUndefined_when_header_is_%s',
    (header) => {
      expect(bearerToken(header)).toBeUndefined()
    },
  )
})

describe('hostAllowed', () => {
  it.each([['app.reprise.fyi'], ['app.reprise.fyi:443'], ['APP.Reprise.fyi']])('should_accept_when_host_is_%s', (host) => {
    expect(hostAllowed(new URL(`http://${host}/mcp`), PUBLIC)).toBe(true)
  })

  it.each([['evil.example'], ['app.reprise.fyi.evil.example'], ['localhost']])('should_refuse_when_host_is_%s', (host) => {
    expect(hostAllowed(new URL(`http://${host}/mcp`), PUBLIC)).toBe(false)
  })
})

describe('originAllowed', () => {
  it('should_accept_when_noOriginIsSent', () => {
    expect(originAllowed(null, PUBLIC)).toBe(true)
  })
  it('should_accept_when_theOriginIsThePublicOrigin', () => {
    expect(originAllowed('https://app.reprise.fyi', PUBLIC)).toBe(true)
  })
  it.each([['https://evil.example'], ['http://app.reprise.fyi'], ['null'], ['not a url']])('should_refuse_when_origin_is_%s', (origin) => {
    expect(originAllowed(origin, PUBLIC)).toBe(false)
  })
})

describe('isJsonContentType', () => {
  it.each([['application/json'], ['application/json; charset=utf-8'], ['Application/JSON']])('should_accept_%s', (value) => {
    expect(isJsonContentType(value)).toBe(true)
  })
  it.each([[null], ['text/plain'], ['application/jsonx'], ['multipart/form-data']])('should_refuse_%s', (value) => {
    expect(isJsonContentType(value)).toBe(false)
  })
})

describe('responses', () => {
  it('should_carryABearerChallenge_when_authenticationIsMissing', async () => {
    const response = challenge('https://h/.well-known/oauth-protected-resource/mcp')
    expect(response.status).toBe(401)
    expect(response.headers.get('www-authenticate')).toBe('Bearer resource_metadata="https://h/.well-known/oauth-protected-resource/mcp"')
    expect(await response.text()).toContain('Authorization: Bearer')
  })
  it('should_nameInvalidToken_when_theChallengeIsForARejectedToken', () => {
    expect(challenge('https://h/m', true).headers.get('www-authenticate')).toBe('Bearer error="invalid_token", resource_metadata="https://h/m"')
  })
  it('should_setStatusTextAndExtraHeaders_when_plainIsBuilt', async () => {
    const response = plain(405, 'Method not allowed', { allow: 'POST' })
    expect(response.status).toBe(405)
    expect(response.headers.get('allow')).toBe('POST')
    expect(response.headers.get('content-type')).toBe('text/plain; charset=utf-8')
    expect(await response.text()).toBe('Method not allowed')
  })
  it('should_keepOnlyThePrefixSettingsShows_when_labellingAToken', () => {
    expect(tokenLabel('rpr_live_ABCDEFGHsecretpart')).toBe('rpr_live_ABCDEFGH')
    expect(tokenLabel('rpr_oat_ABCDEFGHrest')).toBe('rpr_oat_ABCDEFGH')
  })
})
