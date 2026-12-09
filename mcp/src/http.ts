#!/usr/bin/env node
import { ConfigError } from './config.js'
import { loadHttpConfig, type HttpConfig } from './http/config.js'
import { createHandler } from './http/handler.js'
import { createNodeServer } from './http/node.js'

let config: HttpConfig | undefined
try {
  config = loadHttpConfig(process.env)
} catch (error) {
  const message = error instanceof ConfigError ? `Invalid configuration: ${error.message}` : 'Startup failed.'
  process.stderr.write(`${message}\n`)
  process.exitCode = 2
}

if (config !== undefined) {
  const handler = createHandler({ config, fetchImpl: fetch, now: Date.now, log: (line) => process.stderr.write(`${line}\n`) })
  const server = createNodeServer(handler)
  server.listen(config.port, '0.0.0.0', () => process.stderr.write(`Reprise MCP listening on ${String(config?.port)}\n`))
  process.on('SIGTERM', () => server.close())
}
