import { describe, expect, it } from 'vitest'
import { NAVIGATION_DENYLIST } from './swNavigation'

const denied = (path: string) => NAVIGATION_DENYLIST.some((re) => re.test(path))

describe('NAVIGATION_DENYLIST', () => {
  it.each([['/mcp'], ['/mcp?x=1'], ['/mcp/'], ['/.well-known/oauth-protected-resource/mcp'], ['/api/v1/oauth/authorize?client_id=x']])(
    'should_leaveToTheNetwork_when_navigatingTo_%s',
    (path) => {
      expect(denied(path)).toBe(true)
    },
  )

  it.each([['/'], ['/routines'], ['/mcpx'], ['/settings/mcp'], ['/sessions/123'], ['/apiary']])('should_serveTheShell_when_navigatingTo_%s', (path) => {
    expect(denied(path)).toBe(false)
  })
})
