import type { GatewayStatus } from './types';

/** What the buffer chart remembers of each state event. Times are those of the server. */
export interface Sample {
  at: number;
  startedAt: string;
  buffered: number;
  brokerUp: boolean;
}

export const HISTORY_MS = 5 * 60_000;
/** A longer hole means nothing was received: the line is broken there. */
export const GAP_MS = 3500;

export function toSample(status: GatewayStatus): Sample {
  return {
    at: Date.parse(status.timestamp),
    startedAt: status.startedAt,
    buffered: status.messages.buffered,
    brokerUp: status.links.MQTT.status === 'UP',
  };
}

export function appendSample(history: readonly Sample[], sample: Sample): readonly Sample[] {
  const last = history.at(-1);
  // A restarted gateway starts another story.
  if (!last || last.startedAt !== sample.startedAt) return [sample];
  if (sample.at <= last.at) return history;
  return [...history.filter((s) => s.at >= sample.at - HISTORY_MS), sample];
}

/** Consecutive samples without holes between them. */
export function segments(history: readonly Sample[]): Sample[][] {
  const result: Sample[][] = [];
  let previous: Sample | undefined;
  for (const sample of history) {
    if (!previous || sample.at - previous.at > GAP_MS) result.push([]);
    result.at(-1)?.push(sample);
    previous = sample;
  }
  return result;
}

export type Trend = 'growing' | 'draining' | 'steady';

/** How the pending messages changed in the last seconds; small wobbles do not count. */
export function trend(history: readonly Sample[], windowMs = 5000, margin = 10): Trend {
  const last = history.at(-1);
  if (!last) return 'steady';
  const first = history.find((s) => s.at >= last.at - windowMs);
  const change = last.buffered - (first?.buffered ?? last.buffered);
  if (change > margin) return 'growing';
  return change < -margin ? 'draining' : 'steady';
}

/** Round number at the top of the chart. */
export function niceMax(value: number): number {
  if (value <= 10) return 10;
  const scale = 10 ** Math.floor(Math.log10(value));
  const step = [1, 2, 5, 10].find((s) => s * scale >= value) ?? 10;
  return step * scale;
}
