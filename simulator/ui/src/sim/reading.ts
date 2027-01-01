import { formatValue } from './format';
import { TAGS } from './tags';
import type { TagState } from './types';

/** A sample older than this was delayed on purpose: live samples are under a second old. */
export const DELAYED_AFTER_MS = 1500;

/** What the panel says about one tag: what clients see against what is really happening. */
export interface Reading {
  seen: string;
  actual: string;
  /** False when replaying a sample recorded without a value: there is no truth to compare. */
  actualKnown: boolean;
  unit: string;
  bad: boolean;
  /** Clients see something other than the truth, at the precision shown on screen. */
  differs: boolean;
  delayMs: number;
}

export function readTag(tag: TagState, path: string, timestamp: string): Reading {
  const digits = TAGS[path]?.digits ?? 1;
  const bad = tag.quality === 'BAD';
  const seen = formatValue(bad ? null : tag.value, digits);
  const actual = formatValue(tag.actualValue, digits);
  const age = Date.parse(timestamp) - Date.parse(tag.sourceTimestamp);
  return {
    seen,
    actual,
    actualKnown: tag.actualValue !== null,
    unit: tag.unit === 'm3/h' ? 'm³/h' : (tag.unit ?? ''),
    bad,
    differs: !bad && seen !== actual,
    delayMs: !bad && age >= DELAYED_AFTER_MS ? age : 0,
  };
}
