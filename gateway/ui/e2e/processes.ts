import { execFileSync, spawn } from 'node:child_process';
import { connect } from 'node:net';
import { fileURLToPath } from 'node:url';

/** The real simulator, broker and gateway, each in its container, through the project scripts. */
const script = (name: string) => fileURLToPath(new URL(`../../../scripts/${name}`, import.meta.url));

// Nothing of the environment of whoever runs the tests reaches the applications.
const env = Object.fromEntries(
  Object.entries(process.env).filter(([name]) => !name.startsWith('GATEWAY_')),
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

function service(container: string, file: string, args: string[], ready: () => Promise<boolean>) {
  let started = false;
  return {
    async start(): Promise<void> {
      // A container that was just stopped takes a moment to go away.
      await waitFor(() => Promise.resolve(!exists(container)), `no other ${container}`, 15_000);
      const child = spawn(script(file), args, { stdio: 'pipe', env });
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

export const broker = service('industrial-lab-broker', 'run-broker.sh', [], () => listens(1884));
export const simulator = service(
  'industrial-lab-simulator',
  'run-simulator.sh',
  ['--simulator.data-dir=/tmp/recordings'],
  () => answers(8091),
);
export const gateway = service(
  'industrial-lab-gateway',
  'run-gateway.sh',
  [
    // Inside the container: the tests leave nothing in data/ and never see an older buffer.
    '--gateway.buffer.directory=/tmp/buffer',
    '--gateway.reconnect.max-delay=2s',
    '--gateway.opcua.sampling-interval=200ms',
  ],
  () => answers(8093),
);

/** Fails before starting anything if somebody else is using the ports or names. */
export async function startAll(): Promise<void> {
  for (const port of [1884, 4840, 8091, 8093]) {
    if (await listens(port)) throw new Error(`Port ${port} is in use; stop what uses it first.`);
  }
  await broker.start();
  await simulator.start();
  await gateway.start();
}

export function stopAll(): void {
  gateway.stop();
  simulator.stop();
  broker.stop();
}
