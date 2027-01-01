import { defineConfig, devices } from '@playwright/test';

/**
 * Runs against the real applications: the packaged jars of the simulator and the alarms, started by
 * the tests themselves through the scripts. Build them first (scripts/build-ui.sh, then
 * scripts/mvn.sh package). Nothing is sent outside the machine.
 */
export default defineConfig({
  testDir: 'e2e',
  workers: 1,
  timeout: 120_000,
  expect: { timeout: 20_000 },
  reporter: 'list',
  use: {
    ...devices['Desktop Chrome'],
    baseURL: 'http://127.0.0.1:8092',
    locale: 'es-ES',
    trace: 'retain-on-failure',
  },
});
