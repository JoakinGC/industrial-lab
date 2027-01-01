import { tagId } from './tags';
import type { SimState, TagState } from './types';

/** Builders for the tests. */
export const T0 = '2030-01-01T10:00:00.000Z';

export function tag(path: string, patch: Partial<TagState> = {}): TagState {
  return {
    tag: tagId(path),
    type: 'Double',
    unit: '%',
    writable: false,
    value: 50,
    quality: 'GOOD',
    sourceTimestamp: T0,
    actualValue: 50,
    ...patch,
  };
}

export function state(timestamp: string, tags: TagState[] = [tag('Tank.Level')]): SimState {
  return {
    timestamp,
    mode: 'LIVE',
    tags,
    faults: [],
    links: { OPCUA: 'UP', MODBUS: 'UP' },
    recordingId: null,
    replay: null,
  };
}
