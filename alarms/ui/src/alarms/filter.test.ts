import { describe, expect, it } from 'vitest';
import { historyUrl, matches, NO_FILTER, NO_HISTORY_FILTER, toggle } from './filter';
import { formatDuration, formatValue, limit, since } from './format';
import { alarm } from './testData';

describe('matches', () => {
  const one = alarm(1, { message: 'Presión de salida alta', ruleId: 'pressure-high' });

  it('looks for every word without caring about accents', () => {
    expect(matches(one, { ...NO_FILTER, query: 'presion ALTA' })).toBe(true);
    expect(matches(one, { ...NO_FILTER, query: 'bomba' })).toBe(false);
  });

  it('filters by state and priority', () => {
    expect(matches(one, { ...NO_FILTER, state: 'ACTIVE_ACKED' })).toBe(false);
    expect(matches(one, { ...NO_FILTER, priority: 'HIGH' })).toBe(true);
  });
});

describe('historyUrl', () => {
  it('repeats the multiple filters and sends times with a zone', () => {
    const url = historyUrl(
      { ...NO_HISTORY_FILTER, states: ['CLOSED', 'ACTIVE_ACKED'], from: '2026-01-01T10:00' },
      2,
    );
    const query = new URL(url, 'http://x').searchParams;
    expect(query.getAll('state')).toEqual(['CLOSED', 'ACTIVE_ACKED']);
    expect(query.get('page')).toBe('2');
    expect(query.get('from')).toBe(new Date('2026-01-01T10:00').toISOString());
    expect(query.has('to')).toBe(false);
  });

  it('toggles', () => {
    expect(toggle(toggle(['a'], 'b'), 'a')).toEqual(['b']);
  });
});

describe('format', () => {
  it('says how long', () => {
    expect([0, 59_000, 60_000, 61_000, 3_600_000, 90_000_000].map(formatDuration)).toEqual([
      '0 s',
      '59 s',
      '1 min',
      '1 min 1 s',
      '1 h',
      '1 d 1 h',
    ]);
    expect(since('2026-01-01T10:00:05Z', '2026-01-01T10:00:00Z')).toBe('0 s');
  });

  it('shows values and limits', () => {
    expect([formatValue(null, '%'), formatValue(true), formatValue(3.456, 'bar')]).toEqual([
      '—',
      'Sí',
      '3,46 bar',
    ]);
    expect(limit(alarm(1, { type: 'LOW', threshold: 20 }))).toBe('límite ≤ 20 %');
    expect(limit(alarm(1, { threshold: null }))).toBeNull();
  });
});
