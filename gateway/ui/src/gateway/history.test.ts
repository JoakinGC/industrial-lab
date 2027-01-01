import { describe, expect, it } from 'vitest';
import { appendSample, HISTORY_MS, niceMax, segments, trend, type Sample } from './history';

const sample = (at: number, buffered = 0, startedAt = 'a'): Sample => ({
  at,
  buffered,
  startedAt,
  brokerUp: true,
});
const build = (...samples: Sample[]) =>
  samples.reduce<readonly Sample[]>(appendSample, []);

describe('history', () => {
  it('keeps the last minutes and ignores repeated instants', () => {
    const history = build(sample(0), sample(1000), sample(1000), sample(HISTORY_MS + 500));
    expect(history.map((s) => s.at)).toEqual([1000, HISTORY_MS + 500]);
  });

  it('starts again when the gateway restarts', () => {
    expect(build(sample(0, 5), sample(1000, 0, 'b'))).toHaveLength(1);
  });

  it('breaks the line where nothing was received', () => {
    expect(segments(build(sample(0), sample(1000), sample(9000))).map((s) => s.length)).toEqual([2, 1]);
  });

  it('sees the buffer grow and drain, but not wobble', () => {
    expect(trend(build(sample(0, 0), sample(1000, 100)))).toBe('growing');
    expect(trend(build(sample(0, 500), sample(1000, 100)))).toBe('draining');
    expect(trend(build(sample(0, 2), sample(1000, 6)))).toBe('steady');
    expect(trend([])).toBe('steady');
  });

  it('rounds the top of the chart up', () => {
    expect([0, 11, 180, 200, 4100].map(niceMax)).toEqual([10, 20, 200, 200, 5000]);
  });
});
