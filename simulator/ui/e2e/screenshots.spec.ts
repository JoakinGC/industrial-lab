import { expect, test } from '@playwright/test';
import { execFileSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { startSimulator, stopSimulator } from './simulator';

const root = (path: string) => fileURLToPath(new URL(`../../../${path}`, import.meta.url));
const target = (name: string) => root(`docs/screenshots/${name}.png`);
/** Reduces the file to a palette, which looks the same and takes a third of the space. */
const optimize = (name: string) =>
  execFileSync('python3', [root('scripts/optimize-png.py'), target(name)], { stdio: 'inherit' });

test.beforeAll(async () => {
  await startSimulator();
});
test.afterAll(() => {
  stopSimulator();
});

test('screenshots of the panel with faults in progress', async ({ page, request }) => {
  await page.goto('/');
  const trends = page.getByTestId('trends');
  const samples = async () => Number(await trends.getAttribute('data-samples'));
  const reach = (n: number) => expect.poll(samples, { timeout: 90_000 }).toBeGreaterThanOrEqual(n);
  const inject = async (data: object) => {
    expect((await request.post('/api/faults', { data })).status()).toBe(201);
  };

  await reach(10);
  await inject({ type: 'SENSOR_FREEZE', target: 'PumpStation1.Inflow' });
  await inject({ type: 'BAD_QUALITY', target: 'PumpStation1.Outflow', durationSeconds: 8 });
  await inject({ type: 'SENSOR_NOISE', target: 'PumpStation1.Tank.Level', parameters: { stdDev: 4 } });
  await reach(35);
  await inject({ type: 'BAD_QUALITY', target: 'PumpStation1.Pressure' });
  await inject({ type: 'PUMP_TRIP', target: 'PumpStation1.Pump2', durationSeconds: 600 });
  await reach(40);

  // Only what the documentation shows: the first screen of a desktop, in the dark theme.
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.getByRole('button', { name: 'Oscuro' }).click();
  await page.getByRole('button', { name: 'Oscuro' }).blur();
  await page.mouse.move(0, 0);
  await page.screenshot({ path: target('simulator-1440-dark'), animations: 'disabled' });
  optimize('simulator-1440-dark');
});
