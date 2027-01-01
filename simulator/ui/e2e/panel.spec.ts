import { expect, test } from '@playwright/test';
import { startSimulator, stopSimulator } from './simulator';

test.beforeAll(async () => {
  await startSimulator();
});
test.afterAll(() => {
  stopSimulator();
});

test('operates the plant, injects faults and notices a stopped simulator', async ({ page }) => {
  const problems: string[] = [];
  page.on('pageerror', (e) => problems.push(e.message));
  const foreign: string[] = [];
  page.on('request', (r) => {
    if (!r.url().startsWith('http://127.0.0.1:8091/') && !r.url().startsWith('data:')) {
      foreign.push(r.url());
    }
  });

  await page.goto('/');
  const summary = page.getByTestId('summary');
  const level = page.getByTestId('level-value');
  await expect(summary).toContainText('Conectado');
  await expect(level).toContainText(/\d/);
  await expect(page.getByTestId('link-OPCUA')).toContainText('Activo');
  await expect(page.getByText('Sin grabaciones todavía')).toBeVisible();

  await test.step('bad quality is seen and removed', async () => {
    await page.getByRole('button', { name: /^Calidad mala/ }).click();
    const form = page.getByRole('form', { name: 'Calidad mala' });
    await form.getByLabel('Objetivo').selectOption({ label: 'Nivel del depósito' });
    await form.getByRole('button', { name: 'Inyectar fallo' }).click();
    await expect(page.getByTestId('tank')).toContainText('Mala calidad');
    await expect(page.getByTestId('tank')).toContainText('real');
    await expect(summary).toContainText('1 fallo activo');
    await page.getByRole('button', { name: 'Quitar Calidad mala en Nivel del depósito' }).click();
    await expect(page.getByTestId('tank')).not.toContainText('Mala calidad');
    await expect(summary).toContainText('Sin fallos');
  });

  await test.step('a frozen sensor shows seen and real apart', async () => {
    await page.getByRole('button', { name: /^Sensor congelado/ }).click();
    const form = page.getByRole('form', { name: 'Sensor congelado' });
    await form.getByLabel('Objetivo').selectOption({ label: 'Caudal de entrada' });
    await form.getByRole('button', { name: 'Inyectar fallo' }).click();
    await expect(page.getByTestId('readout-inflow')).toContainText('≠ real', { timeout: 20_000 });
    await page.getByRole('button', { name: 'Quitar todos' }).click();
    await expect(page.getByTestId('readout-inflow')).not.toContainText('real');
  });

  await test.step('the API explains a rejected request', async () => {
    await page.route('**/api/tags/**', (route) =>
      route.continue({ postData: JSON.stringify({ value: 'yes' }) }),
    );
    await page.getByRole('button', { name: 'Arrancar bomba 1' }).click();
    await expect(page.getByRole('alert')).toContainText('needs a Boolean value');
    await page.unroute('**/api/tags/**');
    await page.getByRole('alert').getByRole('button', { name: 'Cerrar' }).click();
  });

  await test.step('pumps obey in manual mode', async () => {
    await page.getByRole('button', { name: 'Manual' }).click();
    await expect(page.getByRole('button', { name: 'Manual' })).toHaveAttribute('aria-pressed', 'true');
    const pump2 = page.getByTestId('pump-2');
    await expect(pump2).toContainText('Parada');
    await page.getByRole('button', { name: 'Arrancar bomba 2' }).click();
    await expect(pump2).toContainText('En marcha');
    await page.getByRole('button', { name: 'Parar bomba 2' }).click();
    await expect(pump2).toContainText('Parada');
  });

  await test.step('records, replays and blocks commands meanwhile', async () => {
    await page.getByRole('button', { name: 'Empezar a grabar' }).click();
    await expect(summary).toContainText('Grabando');
    const samples = async () => Number(await page.getByTestId('trends').getAttribute('data-samples'));
    const before = await samples();
    await expect.poll(samples).toBeGreaterThan(before + 2);
    await page.getByRole('button', { name: 'Parar grabación' }).click();
    await page.getByLabel('Velocidad de reproducción').selectOption('0.5');
    await page.getByRole('button', { name: 'Reproducir', exact: true }).click();
    await expect(summary).toContainText('Reproducción');
    await expect(page.getByText('Órdenes deshabilitadas')).toBeVisible();
    await expect(page.getByRole('button', { name: 'Arrancar bomba 1' })).toBeDisabled();
    await page.getByRole('button', { name: 'Parar reproducción' }).click();
    await expect(summary).toContainText('En vivo');
  });

  expect(problems).toEqual([]);
  expect(foreign).toEqual([]);

  await test.step('warns when the simulator stops and recovers when it returns', async () => {
    stopSimulator();
    await expect(page.getByText('Conexión con el servidor perdida')).toBeVisible();
    await expect(summary).toContainText('Sin conexión');
    await expect(page.getByTestId('live-data')).toContainText('Datos antiguos');
    await expect(page.getByRole('button', { name: 'Arrancar bomba 1' })).toBeDisabled();
    await startSimulator();
    await expect(summary).toContainText('Conectado', { timeout: 20_000 });
    await expect(page.getByText('Conexión con el servidor perdida')).toBeHidden();
  });
});
