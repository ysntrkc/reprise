import { ConfigError, envUrl, loadBaseUrl } from '../config.js'

export interface HttpConfig {
  /** The REST base including `/api/v1`; inside compose this is `http://api:8080/api/v1`. */
  readonly baseUrl: URL
  /** The URL users enter in their client; its hostname is the only accepted `Host`, its origin the only accepted `Origin`. */
  readonly publicUrl: URL
  /** The origin of the sign-in server (Reprise itself); the protected-resource metadata names it. */
  readonly authorizationServer: URL
  readonly port: number
}

const DEFAULT_PORT = 8090

function loadPublicUrl(env: NodeJS.ProcessEnv): URL {
  const url = envUrl(env, 'MCP_PUBLIC_URL', { required: 'MCP_PUBLIC_URL is required in HTTP mode.', example: 'https://host/mcp', httpsOnly: true })
  if (url.pathname === '/' || url.pathname === '') throw new ConfigError('MCP_PUBLIC_URL must name the endpoint path, such as /mcp.')
  return url
}

function loadAuthorizationServer(env: NodeJS.ProcessEnv): URL {
  const url = envUrl(env, 'MCP_AUTHORIZATION_SERVER', {
    required: 'MCP_AUTHORIZATION_SERVER is required in HTTP mode.',
    example: 'https://host',
    httpsOnly: true,
  })
  if (url.pathname !== '/') throw new ConfigError('MCP_AUTHORIZATION_SERVER must be an origin with no path.')
  return url
}

function loadPort(env: NodeJS.ProcessEnv): number {
  const raw = env['MCP_HTTP_PORT']
  if (raw == null || raw === '') return DEFAULT_PORT
  if (!/^\d+$/.test(raw)) throw new ConfigError('MCP_HTTP_PORT must be an integer from 1 to 65535.')
  const port = Number(raw)
  if (port < 1 || port > 65535) throw new ConfigError('MCP_HTTP_PORT must be an integer from 1 to 65535.')
  return port
}

/** HTTP mode: every caller brings its own token, so the server must not be given one. */
export function loadHttpConfig(env: NodeJS.ProcessEnv): HttpConfig {
  const token = env['REPRISE_API_TOKEN']
  if (token != null && token !== '') {
    throw new ConfigError('REPRISE_API_TOKEN must not be set in HTTP mode; each caller sends its own token.')
  }
  return {
    baseUrl: loadBaseUrl(env, { allowSingleLabelHttp: true }),
    publicUrl: loadPublicUrl(env),
    authorizationServer: loadAuthorizationServer(env),
    port: loadPort(env),
  }
}
