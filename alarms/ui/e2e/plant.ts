import { expect, type APIRequestContext } from '@playwright/test';

/** What the tests do to the simulated plant, and to the alarms through their API. */
const SIMULATOR = 'http://127.0.0.1:8091/api';

export async function write(request: APIRequestContext, tag: string, value: boolean) {
  const answer = await request.post(`${SIMULATOR}/tags/PumpStation1.${tag}`, { data: { value } });
  expect(answer.ok()).toBe(true);
}

export async function inject(request: APIRequestContext, type: string, target: string) {
  const answer = await request.post(`${SIMULATOR}/faults`, { data: { type, target } });
  expect(answer.ok()).toBe(true);
}

export async function clearFaults(request: APIRequestContext) {
  expect((await request.delete(`${SIMULATOR}/faults`)).ok()).toBe(true);
}

export async function tripPump(request: APIRequestContext, pump: 1 | 2) {
  await write(request, 'AutoMode', false);
  await inject(request, 'PUMP_TRIP', `PumpStation1.Pump${pump}`);
  await write(request, `Pump${pump}.Command`, true);
}
