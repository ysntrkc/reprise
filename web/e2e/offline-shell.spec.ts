import { expect, test, type BrowserContext } from '@playwright/test'
import { spawn } from 'node:child_process'
import path from 'node:path'

/**
 * Offline shell without Playwright emulation (spec 2026-10-17 R4b).
 *
 * Playwright WebKit's offline emulation fails every navigation before the service worker answers
 * (spike 2026-10-17, spec §3 and R4), so `gotoOffline` in `helpers.ts` routes around this during
 * journey specs.
 *
 * This test proves that the service worker genuinely serves a never-visited URL with the origin
 * server completely gone, on both engines (Chromium and WebKit), without Playwright's offline
 * emulation.
 *
 * It starts its own `vite preview` on port 4174 from the built `dist/` (which is already built by
 * the global webServer configuration), opens `/login` there, waits for the service worker to
 * control the page, kills that server's process group, confirms the origin is unreachable from Node,
 * then opens a never-visited URL (`/login?offline-probe=<timestamp>`) in a new page and asserts the
 * sign-in screen renders.
 *
 * It needs no API (no sign-in), so port 4174 needs no CORS entry. Its own port ensures the shared
 * 4173 preview server is never touched.
 */
test('should_openTheSignInScreen_when_theServerIsGoneAndTheWorkerControlsThePage', async ({
  browser,
}) => {
  const child = spawn('npx', ['vite', 'preview', '--port', '4174', '--strictPort'], {
    // `web/`, where the config lives and `dist/` was built; `__dirname` is not defined under ESM.
    cwd: path.dirname(test.info().config.configFile ?? path.resolve('playwright.config.ts')),
    detached: true,
    stdio: 'ignore',
  })
  child.on('error', () => {
    // Handled by readiness poll failure if process fails to spawn
  })

  let context: BrowserContext | undefined
  try {
    const startDeadline = Date.now() + 30_000
    let ready = false
    while (Date.now() < startDeadline) {
      try {
        const response = await fetch('http://localhost:4174/login')
        if (response.ok) {
          ready = true
          break
        }
      } catch {
        // Preview server not accepting connections yet
      }
      await new Promise((resolve) => setTimeout(resolve, 100))
    }
    if (!ready) {
      throw new Error('Vite preview server on port 4174 failed to start within 30 seconds')
    }

    context = await browser.newContext()
    const page = await context.newPage()
    await page.goto('http://localhost:4174/login')
    await page.waitForFunction(() => navigator.serviceWorker.controller !== null)

    if (child.pid !== undefined) {
      try {
        process.kill(-child.pid, 'SIGTERM')
      } catch {
        // Process group may have already exited
      }
    }

    const killDeadline = Date.now() + 10_000
    let rejected = false
    while (Date.now() < killDeadline) {
      try {
        await fetch('http://localhost:4174/')
      } catch {
        rejected = true
        break
      }
      await new Promise((resolve) => setTimeout(resolve, 100))
    }
    if (!rejected) {
      throw new Error('Vite preview server on port 4174 did not stop within 10 seconds')
    }

    const fresh = await context.newPage()
    await fresh.goto('http://localhost:4174/login?offline-probe=' + Date.now())
    await expect(fresh.getByRole('heading', { name: 'Sign in' })).toBeVisible()
  } finally {
    if (child.pid !== undefined) {
      try {
        process.kill(-child.pid, 'SIGTERM')
      } catch {
        // Already terminated
      }
    }
    if (context) {
      await context.close()
    }
  }
})
