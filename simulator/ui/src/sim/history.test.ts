import { describe, expect, it } from 'vitest';
import { appendSample, runs, type Sample } from './history';
import { state, tag } from './testState';

const at = (seconds: number) => new Date(Date.UTC(2030, 0, 1, 10, 0, seconds)).toISOString();

describe('history', () => {
  it('keeps seen and actual apart, with no seen value when the quality is bad', () => {
    const [sample] = appendSample(
      [],
      state(at(0), [tag('Tank.Level', { value: null, quality: 'BAD', actualValue: 61 })]),
    );
    expect(sample!.series['Tank.Level']).toEqual({
      seen: null,
      actual: 61,
      bad: true,
      differs: false,
    });
  });

  it('forgets samples older than five minutes and does not repeat one', () => {
    let history: readonly Sample[] = [];
    for (const s of [0, 1, 1, 301]) history = appendSample(history, state(at(s)));
    expect(history.map((h) => h.t)).toEqual([Date.parse(at(301))]);
  });

  it('starts again if the server clock goes back', () => {
    const history = appendSample(appendSample([], state(at(100))), state(at(1)));
    expect(history).toHaveLength(1);
  });

  it('does not join points across a reception gap', () => {
    let history: readonly Sample[] = [];
    for (const s of [0, 1, 20, 21]) history = appendSample(history, state(at(s)));
    expect(runs(history, () => true).map((r) => r.length)).toEqual([2, 2]);
  });

  it('splits runs where the test fails', () => {
    let history: readonly Sample[] = [];
    for (const s of [0, 1, 2]) history = appendSample(history, state(at(s)));
    expect(runs(history, (s) => s.t !== Date.parse(at(1))).map((r) => r.length)).toEqual([1, 1]);
  });
});
