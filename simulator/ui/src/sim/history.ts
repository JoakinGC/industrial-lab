import { readTag } from './reading';
import { findTag } from './tags';
import type { SimState } from './types';

export const HISTORY_MS = 5 * 60_000;
/** Points further apart than this are not joined: something was not received. */
export const GAP_MS = 2500;

export const SERIES = ['Tank.Level', 'Inflow', 'Outflow'] as const;
export type SeriesKey = (typeof SERIES)[number];

export interface Point {
  seen: number | null;
  actual: number | null;
  bad: boolean;
  differs: boolean;
}

export interface Sample {
  t: number;
  series: Record<SeriesKey, Point>;
}

function point(state: SimState, path: SeriesKey): Point {
  const tag = findTag(state, path);
  if (!tag) return { seen: null, actual: null, bad: false, differs: false };
  const reading = readTag(tag, path, state.timestamp);
  return {
    seen: typeof tag.value === 'number' && !reading.bad ? tag.value : null,
    actual: typeof tag.actualValue === 'number' ? tag.actualValue : null,
    bad: reading.bad,
    differs: reading.differs,
  };
}

export function appendSample(history: readonly Sample[], state: SimState): readonly Sample[] {
  const t = Date.parse(state.timestamp);
  const last = history.at(-1);
  // A clock that goes back means another server run; its past is not ours.
  const kept = last && t < last.t ? [] : history.filter((s) => s.t > t - HISTORY_MS && s.t !== t);
  return [
    ...kept,
    {
      t,
      series: {
        'Tank.Level': point(state, 'Tank.Level'),
        Inflow: point(state, 'Inflow'),
        Outflow: point(state, 'Outflow'),
      },
    },
  ];
}

/** Consecutive runs of samples that satisfy `test`, without crossing reception gaps. */
export function runs(samples: readonly Sample[], test: (s: Sample) => boolean): Sample[][] {
  const result: Sample[][] = [];
  let current: Sample[] = [];
  for (const sample of samples) {
    const previous = current.at(-1);
    if (previous && sample.t - previous.t > GAP_MS) {
      result.push(current);
      current = [];
    }
    if (test(sample)) {
      current.push(sample);
    } else if (current.length > 0) {
      result.push(current);
      current = [];
    }
  }
  if (current.length > 0) result.push(current);
  return result;
}
