import { execFileSync, spawn } from 'node:child_process';
import { mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { connect } from 'node:net';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

/** The real simulator and alarm engine, each in its container, through the project scripts. */
const script = (name: string) => fileURLToPath(new URL(`../../../scripts/${name}`, import.meta.url));

// Nothing of the environment of whoever runs the tests reaches the applications: in particular no
// real webhook or Telegram bot.
const env = Object.fromEntries(
  Object.entries(process.env).filter(([name]) => !name.startsWith('ALARMS_')),
);

const exists = (container: string) => {
  try {
    execFileSync('docker', ['container', 'inspect', container], { stdio: 'ignore' });
    return true;
  } catch {
    return false;
  }
};

const answers = (port: number) =>
  fetch(`http://127.0.0.1:${port}/actuator/health`).then(
    (r) => r.ok,
    () => false,
  );

const listens = (port: number) =>
  new Promise<boolean>((resolve) => {
    const socket = connect(port, '127.0.0.1');
    socket.once('connect', () => {
      socket.destroy();
      resolve(true);
    });
    socket.once('error', () => resolve(false));
  });

function service(
  container: string,
  file: string,
  args: string[],
  ready: () => Promise<boolean>,
  extra: Record<string, string> = {},
) {
  let started = false;
  return {
    async start(): Promise<void> {
      // A container that was just stopped takes a moment to go away.
      await waitFor(() => Promise.resolve(!exists(container)), `no other ${container}`, 15_000);
      const child = spawn(script(file), args, { stdio: 'pipe', env: { ...env, ...extra } });
      started = true;
      let output = '';
      child.stdout.on('data', (d: Buffer) => (output += d.toString()));
      child.stderr.on('data', (d: Buffer) => (output += d.toString()));
      await waitFor(async () => {
        if (child.exitCode !== null) throw new Error(`${container} stopped:\n${output.slice(-3000)}`);
        return ready();
      }, `${container} to be ready`);
    },
    /** Only what these tests started. */
    stop(): void {
      if (!started) return;
      started = false;
      execFileSync('docker', ['stop', container], { stdio: 'ignore' });
    },
  };
}

async function waitFor(condition: () => Promise<boolean>, what: string, timeout = 60_000) {
  const deadline = Date.now() + timeout;
  while (!(await condition())) {
    if (Date.now() > deadline) throw new Error(`Timed out waiting for ${what}`);
    await new Promise((resolve) => setTimeout(resolve, 200));
  }
}

export const simulator = service(
  'industrial-lab-simulator',
  'run-simulator.sh',
  ['--simulator.data-dir=/tmp/recordings'],
  () => answers(8091),
);

const engine = (extra: Record<string, string>) =>
  service(
    'industrial-lab-alarms',
    'run-alarms.sh',
    [
      // Inside the container: the tests never touch the database in data/.
      '--alarms.database=/tmp/alarms.db',
      '--alarms.notices.attempts=1',
    ],
    () => answers(8092),
    // A closed local port stands for a webhook that fails.
    { ALARMS_WEBHOOK_URL: 'http://127.0.0.1:9/hook', ...extra },
  );

export const alarms = engine({});

/** Rules that are all true in a healthy plant, so that eighty alarms rise at once. */
function floodRules(): string {
  const priorities = ['LOW', 'MEDIUM', 'HIGH', 'CRITICAL'];
  const rule = (body: string) => `    - { ${body}, activation-delay: 0s, normalization-delay: 0s }`;
  const lines = Array.from({ length: 70 }, (_, i) =>
    rule(
      `id: flood-level-${i}, type: HIGH, tag: PumpStation1.Tank.Level, threshold: ${1 + (i % 9)}, ` +
        `priority: ${priorities[(i * 7) % 4] ?? 'LOW'}, message: "Aviso de prueba ${i + 1}: nivel presente"`,
    ),
  );
  for (let i = 0; i < 6; i += 1) {
    // These lose their data when the pressure goes bad.
    lines.push(
      rule(
        `id: flood-pressure-${i}, type: HIGH, tag: PumpStation1.Pressure, threshold: ${-1 - i}, ` +
          `priority: HIGH, message: "Aviso de prueba ${i + 71}: presión presente"`,
      ),
    );
  }
  for (let i = 0; i < 4; i += 1) {
    // These end when the plant is put in manual mode.
    lines.push(
      rule(
        `id: flood-auto-${i}, type: BOOLEAN, tag: PumpStation1.AutoMode, active-when: true, ` +
          `priority: MEDIUM, message: "Aviso de prueba ${i + 77}: modo automático"`,
      ),
    );
  }
  return `alarms:\n  rules:\n${lines.join('\n')}\n`;
}

let folder: string | null = null;
let flooded: ReturnType<typeof engine> | null = null;

export async function startFlood(): Promise<void> {
  folder = mkdtempSync(join(tmpdir(), 'industrial-lab-flood-'));
  const config = join(folder, 'flood.yml');
  writeFileSync(config, floodRules());
  flooded = engine({ ALARMS_CONFIG: config });
  await flooded.start();
}

/** Fails before starting anything if somebody else is using the ports or names. */
export async function startAll(): Promise<void> {
  for (const port of [4840, 8091, 8092]) {
    if (await listens(port)) throw new Error(`Port ${port} is in use; stop what uses it first.`);
  }
  await simulator.start();
}

export function stopAll(): void {
  alarms.stop();
  flooded?.stop();
  simulator.stop();
  if (folder) rmSync(folder, { recursive: true, force: true });
}
