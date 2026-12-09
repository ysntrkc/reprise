import type { HttpConfig } from './config.js'

/**
 * Every API scope except `symptoms:*`: health records reach a third-party model only through a
 * deliberately created personal token, never through a sign-in consent. `oauthMetadata.test.ts`
 * compares this list with the API's scope enum, so it cannot drift silently.
 */
export const GRANTABLE_SCOPES: readonly string[] = [
  'analytics:read',
  'exercises:read',
  'exercises:write',
  'measurements:read',
  'measurements:write',
  'places:read',
  'routines:read',
  'routines:write',
  'sessions:read',
  'sessions:write',
]

const WELL_KNOWN = '/.well-known/oauth-protected-resource'

/** RFC 9728 location of this resource's metadata, on the authorization server's origin (Caddy routes it here). */
export function metadataUrl(config: HttpConfig): string {
  return `${config.authorizationServer.origin}${WELL_KNOWN}${config.publicUrl.pathname}`
}

export function isMetadataPath(pathname: string, publicUrl: URL): boolean {
  return pathname === WELL_KNOWN || pathname === `${WELL_KNOWN}${publicUrl.pathname}`
}

export function protectedResourceMetadata(config: HttpConfig): Response {
  return new Response(
    JSON.stringify({
      resource: config.publicUrl.href,
      authorization_servers: [config.authorizationServer.origin],
      scopes_supported: GRANTABLE_SCOPES,
      bearer_methods_supported: ['header'],
      resource_name: 'Reprise',
    }),
    { status: 200, headers: { 'content-type': 'application/json', 'cache-control': 'max-age=300' } },
  )
}
