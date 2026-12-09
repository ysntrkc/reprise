#!/usr/bin/env node
import { StdioServerTransport } from '@modelcontextprotocol/server/stdio'
import { buildServer } from './server.js'
import { start } from './startup.js'

const code = await start(process.env, fetch, process.stderr, async (scopes, client) => {
  await buildServer(client, scopes).connect(new StdioServerTransport())
})
if (code !== 0) process.exitCode = code
