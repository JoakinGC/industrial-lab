import { defineConfig, devices } from '@playwright/test';

/**
 * Runs against the real simulator: its packaged jar, started by the tests themselves through
 * scripts/run-simulator.sh. Build it first (scripts/build-ui.sh, then scripts/mvn.sh package).
 */
export default defineConfig({
  testDir: 'e2e',
  workers: 1,
  timeout: 120_000,
  expect: { timeout: 10_000 },
  reporter: 'list',
  use: {
    ...devices['Desktop Chrome'],
    baseURL: 'http://127.0.0.1:8091',
    locale: 'es-ES',
    trace: 'retain-on-failure',
  },
});
