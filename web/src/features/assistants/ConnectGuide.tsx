import type { ReactNode } from 'react'
import { Link, useSearchParams } from 'react-router'
import { TOUCH_MIN_CLASS } from '../../components/ui/touch'
import { useCopy } from '../../lib/useCopy'

export const MCP_URL = `${window.location.origin}/mcp`
const LOCAL_SETUP_URL = 'https://github.com/ysntrkc/reprise/blob/main/docs/reprise-mcp-server.md#local-setup--stdio'
const BUTTON_CLASS = `${TOUCH_MIN_CLASS} inline-flex items-center justify-center rounded-control border border-line px-3 text-sm text-ink`

const TABS = [
  { id: 'chatgpt', label: 'ChatGPT' },
  { id: 'claude', label: 'Claude' },
  { id: 'claude-code', label: 'Claude Code' },
  { id: 'computer', label: 'On your computer' },
] as const
type TabId = (typeof TABS)[number]['id']

function Code({ children }: { children: ReactNode }) {
  return <code className="rounded-control bg-surface px-1 font-mono text-xs break-all">{children}</code>
}

function CopyUrl() {
  const { copied, copyError, copy } = useCopy()

  return (
    <div className="mb-3">
      <p className="mb-1 text-xs text-ink-dim">Reprise connector URL</p>
      <div className="flex items-center gap-2">
        <code className="min-w-0 flex-1 rounded-control border border-line px-2 py-2 font-mono text-xs break-all text-ink">{MCP_URL}</code>
        <button type="button" className={BUTTON_CLASS} onClick={() => void copy(MCP_URL)}>{copied ? 'Copied' : 'Copy'}</button>
      </div>
      {copyError && <p role="status" className="mt-1 text-xs text-ink-dim">Select and copy it manually</p>}
    </div>
  )
}

function Steps({ tab }: { tab: TabId }) {
  switch (tab) {
    case 'chatgpt':
      return (
        <ol className="list-decimal space-y-2 pl-5">
          <li>In ChatGPT on the web, open Settings → Apps &amp; Connectors → Advanced and turn on Developer mode. It needs a paid plan.</li>
          <li>Create a connector named "Reprise" with the URL above, and authentication OAuth.</li>
          <li>Choose Connect. A Reprise page opens: sign in if asked, choose what ChatGPT may do, and approve.</li>
          <li>In a chat, enable the Reprise connector from the tools menu.</li>
        </ol>
      )
    case 'claude':
      return (
        <ol className="list-decimal space-y-2 pl-5">
          <li>On claude.ai, open Settings → Connectors and choose "Add custom connector".</li>
          <li>Enter "Reprise" and the URL above, leave the OAuth client fields empty, and add it.</li>
          <li>Choose Connect, then sign in to Reprise and approve.</li>
          <li>The connector also appears in Claude Desktop and the Claude mobile app; there is nothing to set up there.</li>
        </ol>
      )
    case 'claude-code':
      return (
        <ol className="list-decimal space-y-2 pl-5">
          <li>Run <Code>{`claude mcp add --transport http reprise ${MCP_URL}`}</Code></li>
          <li>In Claude Code, run <Code>/mcp</Code>, choose reprise, and sign in to Reprise in the browser that opens.</li>
          <li>Or, without signing in: <Link to="/settings/tokens" className="underline">create an API token in Settings</Link> and add <Code>{'--header "Authorization: Bearer <token>"'}</Code> to the command.</li>
        </ol>
      )
    case 'computer':
      return (
        <p>
          Run the MCP server from a checkout over stdio with a personal API token. See the{' '}
          <a href={LOCAL_SETUP_URL} target="_blank" rel="noreferrer" className="underline">local setup guide</a>{' '}
          for the <Code>claude_desktop_config.json</Code> snippet.
        </p>
      )
  }
}

export default function ConnectGuide() {
  const [params, setParams] = useSearchParams()
  const requested = params.get('tab')
  const tab: TabId = TABS.find((t) => t.id === requested)?.id ?? 'chatgpt'

  return (
    <section className="mb-6">
      <h2 className="mb-3 font-condensed text-[13px] font-semibold uppercase tracking-widest text-ink-dim">Connect an assistant</h2>
      <div role="tablist" aria-label="Assistant" className="mb-4 flex gap-1.5 overflow-x-auto pb-2">
        {TABS.map((t) => (
          <button
            key={t.id}
            type="button"
            role="tab"
            id={`tab-${t.id}`}
            aria-selected={t.id === tab}
            aria-controls="assistant-panel"
            className={`${BUTTON_CLASS} shrink-0 ${t.id === tab ? 'border-accent bg-accent-tint font-semibold' : 'text-ink-dim'}`}
            onClick={() => setParams({ tab: t.id }, { replace: true })}
          >
            {t.label}
          </button>
        ))}
      </div>
      <div role="tabpanel" id="assistant-panel" aria-labelledby={`tab-${tab}`} className="text-sm text-ink">
        <CopyUrl />
        <Steps tab={tab} />
        <p className="mt-3 text-xs text-ink-dim">Writing (logging sessions or measurements) works only when the Reprise server's write switch is on.</p>
      </div>
    </section>
  )
}
