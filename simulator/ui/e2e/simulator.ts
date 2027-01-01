import { spawn, execFileSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const script = fileURLToPath(new URL('../../../scripts/run-simulator.sh', import.meta.url));
const NAME = 'industrial-lab-simulator';
let startedHere = false;

export async function startSimulator(): Promise<void> {
  if (await healthy()) {
    throw new Error('Something already answers on port 8091; stop it before running these tests.');
  }
  // Recordings go inside the container, so that the tests leave nothing in data/.
  const child = spawn(script, ['--simulator.data-dir=/tmp/recordings'], { stdio: 'pipe' });
  let output = '';
  child.stdout.on('data', (d: Buffer) => (output += d.toString()));
  child.stderr.on('data', (d: Buffer) => (output += d.toString()));
  const deadline = Date.now() + 60_000;
  while (!(await healthy())) {
    if (child.exitCode !== null || Date.now() > deadline) {
      throw new Error(`The simulator did not start:\n${output.slice(-3000)}`);
    }
    await new Promise((resolve) => setTimeout(resolve, 200));
  }
  startedHere = true;
}

/** Stops the container, only if these tests started it. */
export function stopSimulator(): void {
  if (!startedHere) return;
  execFileSync('docker', ['stop', NAME], { stdio: 'ignore' });
  startedHere = false;
}

async function healthy(): Promise<boolean> {
  try {
    return (await fetch('http://127.0.0.1:8091/actuator/health')).ok;
  } catch {
    return false;
  }
}
