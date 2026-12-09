import { defineConfig, devices } from '@playwright/test'

const PORT = 4173
const baseURL = process.env.E2E_BASE_URL ?? `http://localhost:${PORT}`
// `vite preview` serves the static build with no dev-server proxy, so the app's default relative
// API base (`/api/v1`, from `src/api/instance.ts`) would send every request straight back at the
// preview server instead of the API. Building with this set bakes the real origin into the bundle.
const apiBaseUrl = process.env.E2E_API_BASE_URL ?? 'http://localhost:8080/api/v1'

export default defineConfig({
  testDir: './e2e',
  // Generous, not arbitrary: the journey itself waits up to 75s for the outbox to drain through a
  // fallback poll (see the comment beside that assertion in offline-routine.spec.ts), so the test's
  // own timeout has to clear that plus the steps around it.
  timeout: 120_000,
  fullyParallel: false,
  // The journey mutates one shared account's server-side state — a routine, an outbox row, a sync
  // cursor. A second worker running the same suite at the same time would race the first over that
  // account rather than testing anything.
  workers: 1,
  retries: process.env.CI ? 2 : 0,
  reporter: process.env.CI ? [['html', { open: 'never' }], ['line']] : 'list',
  // Seeds the signed-in account through the real registration endpoint (C5) before any test runs.
  globalSetup: './e2e/global-setup.ts',
  use: {
    baseURL,
    trace: 'retain-on-failure',
  },
  projects: [
    // Two engines, run one after the other against the same account. The gym phone is iOS Safari
    // and the operator has no iPhone, so WebKit with an iPhone profile is the only iOS check there
    // is (spec 2026-10-17 R1). Its 393×659 viewport is Safari's content area, which is what layout
    // sees. Firefox would add CI time and no device anyone here trains with.
    { name: 'chromium', use: { ...devices['Desktop Chrome'] } },
    { name: 'webkit-iphone', use: { ...devices['iPhone 15'] } },
  ],
  webServer: {
    command: `npm run build && npm run preview -- --port ${PORT} --strictPort`,
    url: baseURL,
    reuseExistingServer: !process.env.CI,
    timeout: 180_000,
    env: { VITE_API_BASE_URL: apiBaseUrl },
  },
})
