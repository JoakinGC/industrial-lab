import { describe, expect, it } from 'vitest';
import { arrange, compareAlarms, drift } from './order';
import { alarm } from './testData';

const ids = (rows: { alarm: { id: number } }[]) => rows.map((r) => r.alarm.id);

describe('compareAlarms', () => {
  it('puts first what waits for the operator, then priority, then the oldest', () => {
    const list = [
      alarm(1, { state: 'ACTIVE_ACKED', priority: 'CRITICAL' }),
      alarm(2, { state: 'NORMAL_UNACKED', priority: 'CRITICAL' }),
      alarm(3, { priority: 'LOW' }),
      alarm(5, { priority: 'CRITICAL' }),
      alarm(4, { priority: 'CRITICAL' }),
    ];
    expect(list.sort(compareAlarms).map((a) => a.id)).toEqual([4, 5, 3, 2, 1]);
  });
});

describe('arrange', () => {
  const first = arrange([], [alarm(1), alarm(2)], false);
  const critical = alarm(3, { priority: 'CRITICAL' });

  it('sorts when nobody is working on the list', () => {
    const rows = arrange(first, [alarm(1), alarm(2), critical], false);
    expect(ids(rows)).toEqual([3, 1, 2]);
    expect(drift(rows)).toMatchObject({ added: 0, unsorted: false });
  });

  it('moves nothing while held: news go at the end and are announced', () => {
    const changed = alarm(1, { state: 'ACTIVE_ACKED' });
    const rows = arrange(first, [changed, alarm(2), critical], true);
    expect(ids(rows)).toEqual([1, 2, 3]);
    expect(rows[0]?.alarm.state).toBe('ACTIVE_ACKED');
    expect(drift(rows)).toEqual({ added: 1, worst: 'CRITICAL', gone: 0, unsorted: true });
  });

  it('keeps a row that closes under the operator, and drops it afterwards', () => {
    const held = arrange(first, [alarm(2)], true);
    expect(ids(held)).toEqual([1, 2]);
    expect(held[0]?.gone).toBe(true);
    expect(drift(held).gone).toBe(1);
    expect(ids(arrange(held, [alarm(2)], false))).toEqual([2]);
  });

  it('copes with a flood', () => {
    const flood = Array.from({ length: 80 }, (_, i) => alarm(i + 10));
    const rows = arrange(first, [alarm(1), alarm(2), ...flood], true);
    expect(ids(rows).slice(0, 2)).toEqual([1, 2]);
    expect(rows).toHaveLength(82);
    expect(drift(rows).added).toBe(80);
  });
});
