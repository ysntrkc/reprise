/**
 * Paths the service worker must never answer with the app shell. They are served by other
 * containers (the MCP server, and in sub-project 29 the OAuth endpoints) and a navigation to one
 * must reach the network. Workbox tests these against the path plus query string.
 */
export const NAVIGATION_DENYLIST: RegExp[] = [
  /^\/mcp(?:[/?]|$)/,
  /^\/\.well-known\//,
  /^\/api\//,
]
