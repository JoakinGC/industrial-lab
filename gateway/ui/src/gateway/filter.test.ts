import { describe, expect, it } from 'vitest';
import { filterTags } from './filter';
import { formatBytes, formatDuration, formatShare, formatValue } from './format';
import { tag } from './testStatus';

const tags = [
  tag(),
  tag({ tag: 'Oven.Door', label: null, topic: 'lab/demo/Oven/Door', nodeId: 'i=12', unit: null, quality: null }),
  tag({ tag: 'Oven.Temp', label: null, topic: 'lab/demo/Oven/Temp', nodeId: 's=T', unit: '°C', error: 'no node' }),
];
const names = (query: string, problems = false) => filterTags(tags, query, problems).map((t) => t.tag);

describe('filterTags', () => {
  it('matches every word, whatever the case', () => {
    expect(names('OVEN temp')).toEqual(['Oven.Temp']);
    expect(names('°c')).toEqual(['Oven.Temp']);
    expect(names('  ')).toHaveLength(3);
    expect(names('deposito nivel')).toEqual(['PumpStation1.Tank.Level']);
    expect(names('boiler')).toEqual([]);
  });

  it('can keep only the ones with trouble, unknown quality included', () => {
    expect(names('', true)).toEqual(['Oven.Door', 'Oven.Temp']);
  });
});

describe('format', () => {
  it('shows values and sizes', () => {
    expect([formatValue(null), formatValue(false), formatValue(1.234), formatValue([1, 2])]).toEqual([
      '—',
      'No',
      '1,23',
      '[1,2]',
    ]);
    expect([formatBytes(0), formatBytes(2048), formatBytes(268_435_456)]).toEqual(['0 B', '2 KB', '256 MB']);
    expect([formatShare(0, 100), formatShare(1, 1e9), formatShare(1, 3)]).toEqual(['0 %', '< 0,1 %', '33,3 %']);
    expect([formatDuration(-5), formatDuration(61_000), formatDuration(3_660_000)]).toEqual(['0 s', '1 min 1 s', '1 h 1 min']);
  });
});
