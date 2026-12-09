import type { CallToolResult } from '@modelcontextprotocol/server'

export function textResult(text: string): CallToolResult {
  return { content: [{ type: 'text', text }] }
}

/** A refusal or failure the model reads as text; `isError` marks that nothing it asked for happened. */
export function errorResult(text: string): CallToolResult {
  return { content: [{ type: 'text', text }], isError: true }
}
