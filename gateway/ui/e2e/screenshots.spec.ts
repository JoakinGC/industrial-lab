import { expect, test } from '@playwright/test';
import { execFileSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { broker, startAll, stopAll } from './processes';

const root = (path: string) => fileURLToPath(new URL(`../../../${path}`, import.meta.url));
const target = (name: string) => root(`docs/screenshots/${name}.png`);
/** Reduces the file to a palette, which looks the same and takes a third of the space. */
const optimize = (name: string) =>
  execFileSync('python3', [root('scripts/optimize-png.py'), target(name)], { stdio: 'inherit' });

test.beforeAll(async () => {
  await startAll();
});
test.afterAll(() => {
  stopAll();
});

test('screenshot of the panel with the broker away', async ({ page }) => {
  await page.goto('/');
  const figure = (id: string) => async () =>
    Number((await page.getByTestId(id).innerText()).replace(/\D/g, ''));
  await expect.poll(figure('published'), { timeout: 60_000 }).toBeGreaterThan(150);

  broker.stop();
  await expect.poll(figure('buffered'), { timeout: 90_000 }).toBeGreaterThan(400);
  // Only what the documentation shows: the route of the data and the buffer, in the light theme.
  await page.setViewportSize({ width: 1440, height: 960 });
  await page.getByRole('button', { name: 'Claro' }).click();
  await page.getByRole('button', { name: 'Claro' }).blur();
  await page.mouse.move(0, 0);
  await page.screenshot({ path: target('gateway-outage-1440-light'), animations: 'disabled' });
  optimize('gateway-outage-1440-light');
});
