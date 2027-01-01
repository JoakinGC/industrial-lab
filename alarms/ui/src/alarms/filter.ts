import type { Alarm, OpenState, Priority } from './types';

export interface AlarmFilter {
  query: string;
  state: OpenState | '';
  priority: Priority | '';
}

export const NO_FILTER: AlarmFilter = { query: '', state: '', priority: '' };

const plain = (text: string) =>
  text.normalize('NFD').replace(/\p{Diacritic}/gu, '').toLowerCase();

export function matches(alarm: Alarm, filter: AlarmFilter): boolean {
  if (filter.state && alarm.state !== filter.state) return false;
  if (filter.priority && alarm.priority !== filter.priority) return false;
  const text = plain(`${alarm.message} ${alarm.ruleId} ${alarm.tag ?? ''}`);
  return plain(filter.query)
    .split(/\s+/)
    .every((word) => text.includes(word));
}

export interface HistoryFilter {
  states: string[];
  priorities: string[];
  ruleId: string;
  tag: string;
  /** Values of `datetime-local` inputs, in the time of the browser. */
  from: string;
  to: string;
}

export const NO_HISTORY_FILTER: HistoryFilter = {
  states: [],
  priorities: [],
  ruleId: '',
  tag: '',
  from: '',
  to: '',
};

export const PAGE_SIZE = 25;

export function historyUrl(filter: HistoryFilter, page: number): string {
  const query = new URLSearchParams({ page: String(page), size: String(PAGE_SIZE) });
  filter.states.forEach((s) => query.append('state', s));
  filter.priorities.forEach((p) => query.append('priority', p));
  if (filter.ruleId) query.set('ruleId', filter.ruleId);
  if (filter.tag) query.set('tag', filter.tag);
  for (const [name, value] of [
    ['from', filter.from],
    ['to', filter.to],
  ] as const) {
    const time = new Date(value).getTime();
    if (value && !Number.isNaN(time)) query.set(name, new Date(time).toISOString());
  }
  return `/api/history?${query.toString()}`;
}

export function toggle<T>(list: readonly T[], item: T): T[] {
  return list.includes(item) ? list.filter((x) => x !== item) : [...list, item];
}
