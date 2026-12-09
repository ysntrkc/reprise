import js from '@eslint/js'
import tseslint from 'typescript-eslint'
import globals from 'globals'

export default tseslint.config(
  {
    ignores: [
      'dist',
      'coverage',
      // Playwright's output: traces carry bundled JavaScript that type-aware rules cannot parse.
      'test-results',
      'playwright-report',
      'src/api/types.ts',
      'eslint.config.js',
      // A throwaway placeholder-generation script (C7), not application code — the same
      // reasoning that keeps this config file itself out of type-aware linting.
      'scripts/generate-icons.mjs',
    ],
  },
  js.configs.recommended,
  ...tseslint.configs.recommendedTypeChecked,
  {
    files: ['**/*.{ts,tsx,mts,cts}'],
    ignores: ['src/sw.ts', 'e2e/**', 'playwright.config.ts'],
    languageOptions: {
      globals: { ...globals.browser },
      parserOptions: { projectService: true, tsconfigRootDir: import.meta.dirname },
    },
    rules: {
      '@typescript-eslint/no-floating-promises': 'error',
      '@typescript-eslint/no-misused-promises': 'error',
    },
  },
  {
    // The worker has its own compilation (C1: WebWorker lib, not DOM) so it needs its own
    // tsconfig here too, rather than the app-wide project service.
    files: ['src/sw.ts'],
    languageOptions: {
      globals: { ...globals.serviceworker },
      parserOptions: {
        projectService: false,
        project: ['./tsconfig.worker.json'],
        tsconfigRootDir: import.meta.dirname,
      },
    },
    rules: {
      '@typescript-eslint/no-floating-promises': 'error',
      '@typescript-eslint/no-misused-promises': 'error',
    },
  },
  {
    // The Playwright suite and its config are not included in the app-wide tsconfig (`tsconfig.json`
    // only includes `src`), so the project service above cannot type-check them; they get their own
    // tsconfig, the same treatment `src/sw.ts` gets above. They also run under Node, not a browser.
    files: ['e2e/**/*.ts', 'playwright.config.ts'],
    languageOptions: {
      globals: { ...globals.node },
      parserOptions: {
        projectService: false,
        project: ['./tsconfig.e2e.json'],
        tsconfigRootDir: import.meta.dirname,
      },
    },
    rules: {
      '@typescript-eslint/no-floating-promises': 'error',
      '@typescript-eslint/no-misused-promises': 'error',
    },
  },
)
