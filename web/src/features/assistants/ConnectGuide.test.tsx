import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import ConnectGuide, { MCP_URL } from './ConnectGuide'

function renderGuide(entry = '/settings/assistants') {
  render(<MemoryRouter initialEntries={[entry]}><ConnectGuide /></MemoryRouter>)
}

let writeText: ReturnType<typeof vi.fn>
beforeEach(() => {
  writeText = vi.fn().mockResolvedValue(undefined)
  Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true })
})
afterEach(() => vi.restoreAllMocks())

describe('ConnectGuide', () => {
  it('should_deriveTheUrlFromTheOrigin', () => {
    expect(MCP_URL).toBe(`${window.location.origin}/mcp`)
  })

  it('should_offerFourTabsAndSelectChatGptFirst', () => {
    renderGuide()
    expect(screen.getAllByRole('tab').map((t) => t.textContent)).toEqual(['ChatGPT', 'Claude', 'Claude Code', 'On your computer'])
    expect(screen.getByRole('tab', { name: 'ChatGPT' })).toHaveAttribute('aria-selected', 'true')
    expect(screen.getByText(/developer mode/i)).toBeInTheDocument()
  })

  it('should_preselectTheTab_when_theQueryNamesIt', () => {
    renderGuide('/settings/assistants?tab=claude-code')
    expect(screen.getByRole('tab', { name: 'Claude Code' })).toHaveAttribute('aria-selected', 'true')
    expect(screen.getByText(`claude mcp add --transport http reprise ${MCP_URL}`)).toBeInTheDocument()
    expect(screen.getByText('/mcp', { selector: 'code' })).toBeInTheDocument()
  })

  it('should_fallBackToChatGpt_when_theQueryTabIsUnknown', () => {
    renderGuide('/settings/assistants?tab=bogus')
    expect(screen.getByRole('tab', { name: 'ChatGPT' })).toHaveAttribute('aria-selected', 'true')
  })

  it('should_mentionDesktopAndMobile_on_theClaudeTab', async () => {
    renderGuide()
    await userEvent.click(screen.getByRole('tab', { name: 'Claude' }))
    expect(screen.getByText(/Claude Desktop and the Claude mobile app/)).toBeInTheDocument()
  })

  it('should_linkTheLocalSetupDocs_on_theComputerTab', async () => {
    renderGuide()
    await userEvent.click(screen.getByRole('tab', { name: 'On your computer' }))
    expect(screen.getByRole('link', { name: /local setup/i })).toHaveAttribute(
      'href',
      'https://github.com/ysntrkc/reprise/blob/main/docs/reprise-mcp-server.md#local-setup--stdio',
    )
  })

  it('should_pointToSettingsForAToken_when_claudeCodeTab', () => {
    renderGuide('/settings/assistants?tab=claude-code')
    expect(screen.getByRole('link', { name: 'create an API token in Settings' })).toHaveAttribute('href', '/settings/tokens')
  })

  it.each(['ChatGPT', 'Claude', 'Claude Code', 'On your computer'])('should_showUrlCopyAndWriteNote_on_%s', async (name) => {
    renderGuide()
    await userEvent.click(screen.getByRole('tab', { name }))
    expect(screen.getAllByText(MCP_URL, { exact: false }).length).toBeGreaterThan(0)
    expect(screen.getByText(/write switch is on/)).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Copy' }))
    expect(writeText).toHaveBeenCalledWith(MCP_URL)
    expect(await screen.findByText('Copied')).toBeInTheDocument()
  })

  it('should_notCrash_when_copyIsRejected', async () => {
    writeText.mockRejectedValue(new Error('denied'))
    renderGuide()
    await userEvent.click(screen.getByRole('button', { name: 'Copy' }))
    expect(await screen.findByText('Select and copy it manually')).toBeInTheDocument()
  })
})
