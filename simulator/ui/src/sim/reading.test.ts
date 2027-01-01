import { describe, expect, it } from 'vitest';
import { readTag } from './reading';
import { T0, tag } from './testState';

const read = (patch: Parameters<typeof tag>[1], at = T0) =>
  readTag(tag('Tank.Level', patch), 'Tank.Level', at);

describe('readTag', () => {
  it('sees no difference in a healthy tag', () => {
    expect(read({})).toMatchObject({ differs: false, bad: false, delayMs: 0 });
  });

  it('flags a seen value that is not the real one', () => {
    expect(read({ value: 41.2, actualValue: 63 })).toMatchObject({
      seen: '41,2',
      actual: '63,0',
      differs: true,
    });
  });

  it('ignores differences too small to be shown', () => {
    expect(read({ value: 50.01, actualValue: 50.02 }).differs).toBe(false);
  });

  it('flags a boolean that lies', () => {
    expect(read({ value: true, actualValue: false }).differs).toBe(true);
  });

  it('reports bad quality with the real value, not as a difference', () => {
    expect(read({ value: null, quality: 'BAD' })).toMatchObject({
      bad: true,
      seen: '—',
      actual: '50,0',
      differs: false,
    });
  });

  it('has no real value to offer when a bad sample is replayed', () => {
    expect(read({ value: null, actualValue: null, quality: 'BAD' }).actualKnown).toBe(false);
  });

  it('detects delayed samples by their time stamp', () => {
    expect(read({}, '2030-01-01T10:00:01.000Z').delayMs).toBe(0);
    expect(read({}, '2030-01-01T10:00:05.000Z').delayMs).toBe(5000);
  });
});
