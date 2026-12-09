import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'
import type { HttpConfig } from './config.js'
import { GRANTABLE_SCOPES, isMetadataPath, metadataUrl, protectedResourceMetadata } from './oauthMetadata.js'

const CONFIG: HttpConfig = {
  baseUrl: new URL('http://api:8080/api/v1'),
  publicUrl: new URL('https://h/mcp'),
  authorizationServer: new URL('https://h/'),
  port: 8090,
}

interface Schema {
  properties?: Record<string, { items?: { enum?: string[] } }>
}
const openapi = JSON.parse(readFileSync(new URL('../../../docs/openapi.json', import.meta.url), 'utf8')) as {
  components: { schemas: Record<string, Schema> }
}

describe('protectedResourceMetadata', () => {
  it('should_describeTheResource_when_requested', async () => {
    const response = protectedResourceMetadata(CONFIG)
    expect(response.status).toBe(200)
    expect(response.headers.get('content-type')).toBe('application/json')
    expect(response.headers.get('cache-control')).toBe('max-age=300')
    expect(await response.json()).toEqual({
      resource: 'https://h/mcp',
      authorization_servers: ['https://h'],
      scopes_supported: GRANTABLE_SCOPES,
      bearer_methods_supported: ['header'],
      resource_name: 'Reprise',
    })
  })
})

describe('GRANTABLE_SCOPES', () => {
  it('should_equalTheApiScopeEnumWithoutSymptoms_when_compared', () => {
    const enumOf = openapi.components.schemas['CreateApiTokenRequest']?.properties?.['scopes']?.items?.enum ?? []
    expect(enumOf.length).toBeGreaterThan(0)
    const expected = enumOf.filter((s) => !s.startsWith('symptoms:')).sort()
    expect([...GRANTABLE_SCOPES].sort()).toEqual(expected)
  })

  it('should_matchEveryEnumThatListsSymptoms_when_minusSymptoms', () => {
    const found: string[][] = []
    const walk = (node: unknown): void => {
      if (Array.isArray(node)) {
        if (node.includes('symptoms:read')) found.push(node as string[])
        else node.forEach(walk)
      } else if (node !== null && typeof node === 'object') Object.values(node).forEach(walk)
    }
    walk(openapi)
    expect(found.length).toBeGreaterThan(0)
    for (const list of found) {
      expect([...GRANTABLE_SCOPES].sort()).toEqual(list.filter((s) => !s.startsWith('symptoms:')).sort())
    }
  })
})

describe('metadata paths', () => {
  it.each([
    ['/.well-known/oauth-protected-resource', true],
    ['/.well-known/oauth-protected-resource/mcp', true],
    ['/.well-known/oauth-protected-resource/other', false],
    ['/mcp', false],
  ])('should_matchPath_%s_as_%s', (path, expected) => {
    expect(isMetadataPath(path, CONFIG.publicUrl)).toBe(expected)
  })

  it('should_buildTheMetadataUrl_from_theAuthorizationServerAndThePublicPath', () => {
    expect(metadataUrl(CONFIG)).toBe('https://h/.well-known/oauth-protected-resource/mcp')
  })
})
