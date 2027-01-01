import { expect, test, type Page } from '@playwright/test';
import { execFileSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { clearFaults, inject, tripPump } from './plant';
import { alarms, startAll, stopAll } from './processes';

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

async function acknowledge(page: Page, id: number, comment?: string) {
  const answer = await page.request.post(`/api/alarms/${id}/acknowledge`, {
    data: { by: 'Operador de prueba', ...(comment && { comment }) },
  });
  expect(answer.ok()).toBe(true);
}

test('screenshots of the open alarms, one in each state', async ({ page, request }) => {
  await alarms.start();
  await page.goto('/');
  // One that ends on its own, two tripped pumps, one acknowledged, and one without reliable data.
  await inject(request, 'BAD_QUALITY', 'PumpStation1.Tank.Level');
  await expect(page.getByTestId('alarm-tank-level-bad')).toBeVisible();
  await clearFaults(request);
  await expect(page.getByTestId('alarm-tank-level-bad')).toContainText('Normalizada sin reconocer');
  await tripPump(request, 1);
  await expect(page.getByTestId('alarm-pump1-not-running')).toBeVisible();
  await tripPump(request, 2);
  await expect(page.getByTestId('alarm-pump2-not-running')).toBeVisible();
  const open = (await (await request.get('/api/alarms')).json()) as { id: number; ruleId: string }[];
  const pump2 = open.find((a) => a.ruleId === 'pump2-not-running');
  if (!pump2) throw new Error('No alarm of pump 2');
  await acknowledge(page, pump2.id, 'revisando el cuadro eléctrico');
  await inject(request, 'BAD_QUALITY', 'PumpStation1.Pump2.Running');
  await expect(page.getByTestId('unknown')).toBeVisible();
  await request.post('/api/silences', {
    data: { ruleId: 'pump1-not-running', durationMinutes: 60, reason: 'prueba', by: 'Operador de prueba' },
  });
  await expect(page.getByTestId('silenced')).toBeVisible();
  // Only what the documentation shows: the open alarms on a desktop and on a phone.
  for (const [width, height] of [
    [1440, 900],
    [390, 844],
  ] as const) {
    await page.setViewportSize({ width, height });
    await page.getByRole('button', { name: 'Claro' }).click();
    await page.getByRole('button', { name: 'Claro' }).blur();
    await page.mouse.move(0, 0);
    await page.screenshot({
      path: target(`alarms-${width}-light`),
      fullPage: true,
      animations: 'disabled',
    });
    optimize(`alarms-${width}-light`);
  }
  alarms.stop();
});
