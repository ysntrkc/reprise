/** Raised for invalid startup configuration. The message names the variable and the rule, never a value. */
export class ConfigError extends Error {
  constructor(message: string) {
    super(message)
    this.name = 'ConfigError'
  }
}

export interface Config {
  readonly token: string
  readonly baseUrl: URL
}

const TOKEN_PREFIX = 'rpr_live_'
const LOOPBACK_HOSTS = new Set(['localhost', '127.0.0.1', '[::1]'])

function loadToken(env: NodeJS.ProcessEnv): string {
  const token = env['REPRISE_API_TOKEN']
  if (token == null || token === '') throw new ConfigError('REPRISE_API_TOKEN is required.')
  if (!token.startsWith(TOKEN_PREFIX)) {
    throw new ConfigError(`REPRISE_API_TOKEN must be a Reprise API token starting with ${TOKEN_PREFIX}.`)
  }
  return token
}

export interface UrlRule {
  /** The message when the variable is unset or empty. */
  readonly required: string
  /** Shown when the value does not parse, such as `https://host/api/v1`. */
  readonly example: string
  /** Refuse any scheme but https, before the userinfo and query checks. */
  readonly httpsOnly?: boolean
}

/** Reads one URL variable and refuses userinfo, a query string and a fragment. Every message names the variable, never the value. */
export function envUrl(env: NodeJS.ProcessEnv, name: string, rule: UrlRule): URL {
  const raw = env[name]
  if (raw == null || raw === '') throw new ConfigError(rule.required)
  const url = URL.parse(raw)
  if (url === null) throw new ConfigError(`${name} must be an absolute URL such as ${rule.example}.`)
  if (rule.httpsOnly === true && url.protocol !== 'https:') throw new ConfigError(`${name} must use https.`)
  if (url.username !== '' || url.password !== '') throw new ConfigError(`${name} must not contain credentials (userinfo).`)
  if (url.search !== '' || url.hash !== '') throw new ConfigError(`${name} must not contain a query string or fragment.`)
  return url
}

/** A hostname with no dot (`api`) can only be a private network name, never a public host. */
function isSingleLabel(hostname: string): boolean {
  return hostname !== '' && !hostname.includes('.') && !hostname.includes(':') && !hostname.startsWith('[')
}

export function loadBaseUrl(env: NodeJS.ProcessEnv, options: { allowSingleLabelHttp?: boolean } = {}): URL {
  const url = envUrl(env, 'MCP_API_BASE_URL', { required: 'MCP_API_BASE_URL is required.', example: 'https://host/api/v1' })
  const secure = url.protocol === 'https:'
  const plainAllowed = LOOPBACK_HOSTS.has(url.hostname) || (options.allowSingleLabelHttp === true && isSingleLabel(url.hostname))
  if (!secure && !(url.protocol === 'http:' && plainAllowed)) {
    throw new ConfigError(
      options.allowSingleLabelHttp === true
        ? 'MCP_API_BASE_URL must use https (http is allowed only for localhost, 127.0.0.1, ::1 and single-label internal hostnames).'
        : 'MCP_API_BASE_URL must use https (http is allowed only for localhost, 127.0.0.1 and ::1).',
    )
  }
  return url
}

/** Validates the environment. `MCP_API_BASE_URL` is the REST base including `/api/v1`; nothing is appended. */
export function loadConfig(env: NodeJS.ProcessEnv): Config {
  return { token: loadToken(env), baseUrl: loadBaseUrl(env) }
}
