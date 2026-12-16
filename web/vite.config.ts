// Both `defineConfig` and `configDefaults` come from `vitest/config`, not `vite`: that single
// import is what gives the `test` key below its types, and per `@typescript-eslint/triple-slash-
// reference` that makes the `/// <reference types="vitest/config" />` some projects use instead
// (and this file used to) redundant now that `configDefaults` needs a real value import anyway.
import { configDefaults, defineConfig } from 'vitest/config'
import react from '@vitejs/plugin-react'
import tailwindcss from '@tailwindcss/vite'
import { VitePWA } from 'vite-plugin-pwa'
import { fileURLToPath, URL } from 'node:url'

export default defineConfig({
  plugins: [
    react(),
    tailwindcss(),
    VitePWA({
      strategies: 'injectManifest',
      srcDir: 'src',
      filename: 'sw.ts',
      registerType: 'autoUpdate',
      injectRegister: 'auto',
      // The default globPatterns omit woff2, so without this the faces ship in the bundle but are
      // not precached and the first offline launch falls back to a system stack.
      injectManifest: {
        globPatterns: ['**/*.{js,css,html,ico,png,svg,woff2}'],
      },
      manifest: {
        name: 'Reprise',
        short_name: 'Reprise',
        start_url: '/',
        display: 'standalone',
        // Night's ground, so a cold launch does not flash white before the application paints.
        // The manifest is static and therefore names the default preset only; `applyPreset`
        // updates `<meta name="theme-color">` at runtime when another preset is chosen.
        background_color: '#0b0b0c',
        theme_color: '#0b0b0c',
        icons: [
          { src: '/icons/192.png', sizes: '192x192', type: 'image/png' },
          { src: '/icons/512.png', sizes: '512x512', type: 'image/png' },
          { src: '/icons/maskable-512.png', sizes: '512x512', type: 'image/png', purpose: 'maskable' },
        ],
      },
    }),
  ],
  resolve: {
    alias: { '@': fileURLToPath(new URL('./src', import.meta.url)) },
  },
  test: {
    globals: true,
    environment: 'jsdom',
    setupFiles: ['./vitest.setup.ts'],
    // `e2e/**` holds Playwright specs, which vitest's default `**/*.spec.ts` include pattern would
    // otherwise collect too — their `@playwright/test` import fails under vitest and takes the
    // whole run with it (C2). Extending the default exclude list, rather than replacing it,
    // because that list is what keeps node_modules, dist and friends out of collection already.
    exclude: [...configDefaults.exclude, 'e2e/**'],
    coverage: {
      provider: 'v8',
      reporter: ['text', 'lcov'],
      include: ['src/**/*.{ts,tsx}'],
      exclude: ['src/**/*.test.{ts,tsx}', 'src/main.tsx', 'src/api/types.ts', 'src/sw.ts'],
      // Spec §7: the spine is held to the api module's 85 %, the rest to 80 %. `src/theme` joins
      // the spine — ruled 2026-09-04 — because a broken theme layer breaks every screen at once.
      thresholds: {
        lines: 80,
        'src/db/**': { lines: 85 },
        'src/api/**': { lines: 85 },
        'src/features/session/**': { lines: 85 },
        'src/features/exercise/**': { lines: 85 },
        // The rest of the outbox spine. The reasoning that admits `place` — offline writes
        // through the outbox, and a mirror the rest of the app reads — is true verbatim of
        // `routine`, the archetypal outbox writer, and of `sync`, which settles conflicts by
        // writing that same mirror. Naming only `place` would have left the argument proving
        // more than the list did. All three measure 100% today, so this costs nothing now and
        // is the point at which it would otherwise start to drift.
        'src/features/place/**': { lines: 85 },
        'src/features/routine/**': { lines: 85 },
        'src/features/sync/**': { lines: 85 },
        'src/theme/**': { lines: 85 },
        // Wrong arithmetic here is silent and it prescribes physical loads — the same "breaks
        // everything at once, rots silently" argument that put the contrast table at 85 %.
        'src/features/equipment/**': { lines: 85 },
        'src/features/units/**': { lines: 85 },
        // F-21 writes recommended physical loads from offline evidence; wrong arithmetic is silent.
        'src/features/progression/**': { lines: 85 },
        // Sub-project 10. The same argument that admitted `equipment`: a wrong unit, a wrong
        // rounding or a chart drawn from the wrong series is silent — it looks like data.
        'src/features/stats/**': { lines: 85 },
        // Sub-project 22. A wrong weekly set count or a muscle credited with the wrong sets is
        // silent — it looks like data.
        'src/features/balance/**': { lines: 85 },
        'src/features/recovery/**': { lines: 85 },
        // Sub-project 12a. Measurement ranges, units and chart values fail silently and look like
        // trustworthy health data, so this server-backed feature carries the same bar as Stats.
        'src/features/measurement/**': { lines: 85 },
        // API tokens reveal credentials once; keep the create, copy and revoke flow covered.
        'src/features/apitoken/**': { lines: 85 },
        // Invite codes are credentials that open the account boundary; the status and link rules stay covered.
        'src/features/invite/**': { lines: 85 },
        // Credential and recovery flow; a wrong branch locks people out silently.
        'src/features/auth/**': { lines: 85 },
        // Sub-project 29: the consent page decides what an outside assistant may reach.
        'src/features/assistants/**': { lines: 85 },
        'src/features/share/**': { lines: 85 },
        // Switching a phone off and signing out must drop its push subscription; a missed one keeps
        // delivering one person's reminders to the next person on the device.
        'src/features/reminder/**': { lines: 85 },
        // Sub-project 12b. Symptom validation mirrors the server's; a silent mismatch loses or
        // misfiles a health record, so the diary carries the same bar as measurements.
        'src/features/symptom/**': { lines: 85 },
      },
    },
  },
})
