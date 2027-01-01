import { expect, test, type Page } from '@playwright/test';
import { clearFaults, inject, tripPump, write } from './plant';
import { alarms, startAll, startFlood, stopAll } from './processes';

test.describe.configure({ mode: 'serial' });
test.beforeAll(async () => {
  await startAll();
});
test.afterAll(() => {
  stopAll();
});

function watch(page: Page) {
  const problems: string[] = [];
  page.on('pageerror', (e) => problems.push(e.message));
  page.on('request', (r) => {
    if (!r.url().startsWith('http://127.0.0.1:8092/') && !r.url().startsWith('data:')) {
      problems.push(`foreign request: ${r.url()}`);
    }
  });
  return problems;
}

test('attends an alarm, silences its rule and looks back', async ({ page, request }) => {
  await alarms.start();
  const problems = watch(page);
  await page.goto('/');
  const summary = page.getByTestId('summary');
  const pump1 = page.getByTestId('alarm-pump1-not-running');
  await expect(summary).toContainText('Planta comunicada');
  await expect(page.getByRole('note')).toContainText('No es un sistema de seguridad');
  await expect(page.getByText('Sin alarmas abiertas')).toBeVisible();

  await test.step('a tripped pump raises an alarm', async () => {
    await tripPump(request, 1);
    await expect(pump1).toContainText('Activa sin reconocer');
    await expect(pump1).toContainText('Bomba 1 ordenada pero parada');
    await expect(pump1).toContainText('La condición sigue presente');
  });

  await test.step('what is being typed survives the updates and a new alarm', async () => {
    await pump1.getByRole('button', { name: /^Reconocer:/ }).click();
    await pump1.getByLabel('Tu nombre').fill('Operador de prueba');
    const comment = pump1.getByLabel('Comentario');
    await comment.fill('voy a mir');
    const age = pump1.getByText(/^desde hace/);
    const before = await age.innerText();
    await tripPump(request, 2);
    await expect(page.getByTestId('alarm-pump2-not-running')).toContainText('Nueva');
    await expect(page.getByTestId('held')).toContainText('1 alarma nueva al final');
    await expect(age).not.toHaveText(before);
    await expect(comment).toBeFocused();
    await expect(comment).toHaveValue('voy a mir');
    await comment.pressSequentially('arla');
    // Closing the form or changing view does not lose it either.
    await page.getByRole('button', { name: 'Reglas', exact: true }).click();
    await page.getByRole('button', { name: /^Abiertas/ }).click();
    await expect(comment).toHaveValue('voy a mirarla');
  });

  await test.step('acknowledges it with the keyboard', async () => {
    await pump1.getByLabel('Comentario').press('Enter');
    await expect(pump1).toContainText('Activa reconocida');
    await expect(pump1).toContainText('Reconocida por Operador de prueba');
    await expect(pump1).toContainText('«voy a mirarla»');
    await expect(pump1).toBeFocused();
  });

  await test.step('silences the rule of the other and ends the silence', async () => {
    const pump2 = page.getByTestId('alarm-pump2-not-running');
    await pump2.getByRole('button', { name: /^Silenciar/ }).click();
    const form = pump2.getByRole('form', { name: /^Silenciar:/ });
    await expect(form.getByLabel('Tu nombre')).toHaveValue('Operador de prueba');
    await form.getByLabel('Motivo').fill('mantenimiento de prueba');
    await form.getByRole('button', { name: 'Confirmar silencio' }).click();
    await expect(page.getByTestId('silenced')).toContainText('1 regla silenciada');
    await expect(pump2).toContainText('Silenciada hasta');
    await page.getByRole('button', { name: 'Ver silencios' }).click();
    const active = page.getByTestId('silence-pump2-not-running');
    await expect(active).toContainText('mantenimiento de prueba');
    await active.getByRole('button', { name: /^Terminar el silencio/ }).click();
    await expect(page.getByText('Ninguna regla está silenciada')).toBeVisible();
    await expect(page.getByTestId('silenced')).toBeHidden();
    await expect(page.getByText(/terminado .* por Operador de prueba/)).toBeVisible();
  });

  await test.step('the detail tells what happened and the failed notice', async () => {
    await page.getByRole('button', { name: /^Abiertas/ }).click();
    await pump1.getByRole('button', { name: /^Detalle/ }).click();
    await expect(pump1).toContainText('Reconocida · ');
    await expect(pump1).toContainText('WEBHOOK · Fallido');
  });

  await test.step('history, rules and notices', async () => {
    await page.getByRole('button', { name: 'Historial' }).click();
    const history = page.getByTestId('history');
    await expect(history).toContainText('Bomba 1 ordenada pero parada');
    await expect(history).toContainText('Bomba 2 ordenada pero parada');
    await page.getByLabel('Regla').selectOption('pump1-not-running');
    await expect(history).not.toContainText('Bomba 2');
    await page.getByRole('group', { name: 'Estado' }).getByLabel('Cerrada').check();
    await expect(page.getByText('No hay alarmas con estos filtros')).toBeVisible();
    await page.getByRole('button', { name: 'Quitar filtros' }).click();
    await expect(history).toContainText('Bomba 2');

    await page.getByRole('button', { name: 'Reglas', exact: true }).click();
    await expect(page.getByTestId('rule-pump1-not-running')).toContainText('Alarma abierta');
    await expect(page.getByTestId('rule-tank-level-high')).toContainText('≥ 90 %');

    await page.getByRole('button', { name: /^Avisos/ }).click();
    await expect(page.getByTestId('channel-WEBHOOK')).toContainText('fallidos');
    await expect(page.getByTestId('channel-TELEGRAM')).toContainText('Desactivado');
    await page.getByLabel('Fallido').check();
    await expect(page.getByTestId('notices')).toContainText('Webhook');
    await expect(page.getByTestId('notices')).not.toContainText('Registro local');
  });

  await test.step('shows why the API refuses an action', async () => {
    await page.getByRole('button', { name: /^Abiertas/ }).click();
    const pump2 = page.getByTestId('alarm-pump2-not-running');
    await page.route('**/acknowledge', (route) => route.continue({ postData: '{"by":""}' }));
    await pump2.getByRole('button', { name: /^Reconocer:/ }).click();
    await pump2.getByLabel('Comentario').fill('no se debe perder');
    await pump2.getByRole('button', { name: 'Confirmar reconocimiento' }).click();
    await expect(pump2.getByRole('alert')).toContainText(/by/);
    await expect(pump2.getByLabel('Comentario')).toHaveValue('no se debe perder');
    await page.unroute('**/acknowledge');
    await pump2.getByRole('button', { name: 'Cancelar' }).click();
  });

  await test.step('remembers the name', async () => {
    await page.reload();
    const pump2 = page.getByTestId('alarm-pump2-not-running');
    await pump2.getByRole('button', { name: /^Reconocer:/ }).click();
    await expect(pump2.getByLabel('Tu nombre')).toHaveValue('Operador de prueba');
    await expect(pump2.getByLabel('Comentario')).toBeFocused();
    await pump2.getByRole('button', { name: 'Cancelar' }).click();
  });

  expect(problems).toEqual([]);

  await test.step('marks the data as old without the engine', async () => {
    alarms.stop();
    await expect(page.getByText('Conexión con el servidor perdida')).toBeVisible();
    await expect(summary).toContainText('Sin conexión');
    await expect(page.getByTestId('live-data')).toContainText('Datos antiguos');
    await expect(pump1.getByRole('button', { name: /^Silenciar/ })).toBeDisabled();
  });
});

test('stays usable with eighty alarms', async ({ page, request }) => {
  await clearFaults(request);
  await write(request, 'Pump1.Command', false);
  await write(request, 'Pump2.Command', false);
  await write(request, 'AutoMode', true);
  await startFlood();
  const problems = watch(page);
  await page.goto('/');
  const rows = page.getByRole('list', { name: 'Alarmas abiertas' }).getByRole('listitem');
  await expect(rows).toHaveCount(80);

  await inject(request, 'BAD_QUALITY', 'PumpStation1.Pressure');
  await write(request, 'AutoMode', false);
  await expect(page.getByTestId('unknown')).toHaveCount(6);
  await expect(page.getByTestId('count-NORMAL_UNACKED')).toContainText('4');

  // The order while somebody is on a row: it stays where it is after being acknowledged.
  const order = () => rows.evaluateAll((items) => items.map((i) => i.getAttribute('data-testid')));
  const fifth = rows.nth(4);
  const id = await fifth.getAttribute('data-testid');
  await fifth.getByRole('button', { name: /^Reconocer:/ }).click();
  const before = await order();
  await fifth.getByLabel('Tu nombre').fill('Operador de prueba');
  await fifth.getByRole('button', { name: 'Confirmar reconocimiento' }).click();
  await expect(fifth).toContainText('Activa reconocida');
  expect(await order()).toEqual(before);
  await page.getByRole('button', { name: 'Reordenar ahora' }).click();
  await expect.poll(async () => (await order()).indexOf(id)).toBeGreaterThan(70);

  await page.getByLabel('Buscar').fill('presión');
  await expect(rows).toHaveCount(6);
  await page.getByLabel('Buscar').fill('');
  await page.getByLabel('Prioridad').selectOption('CRITICAL');
  await expect(page.getByText(/^\d+ de 80 abiertas$/)).toBeVisible();
  expect(problems).toEqual([]);
});
