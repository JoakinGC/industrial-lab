import { expect, test, type Page } from '@playwright/test';
import { broker, gateway, startAll, stopAll } from './processes';

test.beforeAll(async () => {
  await startAll();
});
test.afterAll(() => {
  stopAll();
});

const figure = (page: Page, id: string) => async () =>
  Number((await page.getByTestId(id).innerText()).replace(/\D/g, ''));

test('follows the data through an outage of the broker', async ({ page, context }) => {
  const problems: string[] = [];
  page.on('pageerror', (e) => problems.push(e.message));
  const foreign: string[] = [];
  page.on('request', (r) => {
    if (!r.url().startsWith('http://127.0.0.1:8093/') && !r.url().startsWith('data:')) {
      foreign.push(r.url());
    }
  });
  await context.grantPermissions(['clipboard-read', 'clipboard-write']);

  await page.goto('/');
  const verdict = page.getByTestId('verdict');
  const mqtt = page.getByTestId('link-MQTT');
  const level = page.getByTestId('tag-PumpStation1.Tank.Level');

  await test.step('shows that the data arrives, tag by tag', async () => {
    await expect(verdict).toContainText('Los datos están llegando al broker');
    await expect(mqtt).toContainText('Enlace activo');
    await expect(page.getByTestId('link-OPCUA')).toContainText('Enlace activo');
    await expect(level).toContainText('Nivel del depósito');
    await expect(level.locator('.tag-value')).toContainText(/\d/);
    await expect(level).toContainText('Buena');
    await expect.poll(figure(page, 'published')).toBeGreaterThan(0);
    await level.getByRole('button', { name: /Copiar el topic/ }).click();
    expect(await page.evaluate(() => navigator.clipboard.readText())).toBe(
      'lab/demo/PumpStation1/Tank/Level',
    );
  });

  await test.step('filters the tags and keeps the filter across updates', async () => {
    const filter = page.getByLabel('Filtrar etiquetas');
    await filter.fill('pump1');
    await expect(level).toBeHidden();
    await expect(page.getByText('3 de 12 etiquetas')).toBeVisible();
    const before = await figure(page, 'published')();
    await expect.poll(figure(page, 'published')).toBeGreaterThan(before);
    await expect(filter).toHaveValue('pump1');
    await expect(filter).toBeFocused();
    await filter.fill('nothing like this');
    await expect(page.getByText('Ninguna etiqueta coincide')).toBeVisible();
    await filter.fill('');
  });

  await test.step('the buffer fills while the broker is away', async () => {
    broker.stop();
    await expect(mqtt).toContainText('Enlace caído');
    await expect(verdict).toContainText('Los datos no están llegando al broker');
    await expect(page.getByTestId('error-current').first()).toContainText('Problema actual');
    await expect.poll(figure(page, 'buffered'), { timeout: 60_000 }).toBeGreaterThan(150);
    await expect(page.getByTestId('chart-readout')).toContainText('broker caído');
  });

  await test.step('and drains when it is back', async () => {
    await broker.start();
    await expect(mqtt).toContainText('Enlace activo');
    await expect(mqtt).toContainText('1 reconexión');
    await expect.poll(figure(page, 'buffered'), { timeout: 60_000 }).toBeLessThan(20);
    await expect(verdict).toContainText('Los datos están llegando al broker');
    await expect(page.getByTestId('error-resolved').first()).toContainText('ya resuelto');
    await expect(page.getByTestId('discarded')).toHaveText('0');
  });

  expect(problems).toEqual([]);
  expect(foreign).toEqual([]);

  await test.step('marks the data as old without the gateway, and recovers', async () => {
    gateway.stop();
    await expect(page.getByText('Conexión con el servidor perdida')).toBeVisible();
    await expect(page.getByTestId('summary')).toContainText('Sin conexión');
    await expect(page.getByTestId('live-data')).toContainText('Datos antiguos');
    await gateway.start();
    await expect(page.getByTestId('summary')).toContainText('Conectado', { timeout: 30_000 });
    await expect(page.getByText('Conexión con el servidor perdida')).toBeHidden();
  });
});

test('explains an error of the API and cannot hide discarded messages', async ({ page, request }) => {
  await test.step('the detail of a failed request is shown', async () => {
    const refuse = { status: 503, contentType: 'application/problem+json', body: '{"detail":"Nope today"}' };
    await page.route('**/api/**', (route) => route.fulfill(refuse));
    await page.goto('/');
    await expect(page.getByTestId('api-error')).toHaveText('Nope today');
    await page.unrouteAll();
  });

  await test.step('discarded messages are announced at the top', async () => {
    // Filling a real buffer takes far too long: the real state, with that one figure changed.
    const status = (await (await request.get('/api/status')).json()) as {
      messages: { discarded: number };
    };
    status.messages.discarded = 4200;
    await page.route('**/api/stream', (route) =>
      route.fulfill({ contentType: 'text/event-stream', body: `data: ${JSON.stringify(status)}\n\n` }),
    );
    await page.goto('/');
    await expect(page.getByRole('alert').filter({ hasText: 'Se han perdido 4200' })).toBeVisible();
    await expect(page.getByTestId('summary')).toContainText('4200 descartados');
  });
});
