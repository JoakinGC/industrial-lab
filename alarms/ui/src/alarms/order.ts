import type { Alarm, OpenState, Priority } from './types';

/** What is waiting for the operator comes before what somebody already has in hand. */
export const STATE_RANK: Record<OpenState | 'CLOSED', number> = {
  ACTIVE_UNACKED: 0,
  NORMAL_UNACKED: 1,
  ACTIVE_ACKED: 2,
  CLOSED: 3,
};
export const PRIORITY_RANK: Record<Priority, number> = { CRITICAL: 0, HIGH: 1, MEDIUM: 2, LOW: 3 };

/**
 * State, then priority, then the one that has been waiting longest: so a new alarm goes below
 * the others of its kind instead of pushing them down.
 */
export function compareAlarms(a: Alarm, b: Alarm): number {
  return (
    STATE_RANK[a.state] - STATE_RANK[b.state] ||
    PRIORITY_RANK[a.priority] - PRIORITY_RANK[b.priority] ||
    Date.parse(a.raisedAt) - Date.parse(b.raisedAt) ||
    a.id - b.id
  );
}

export interface Row {
  alarm: Alarm;
  /** No longer open, but still on screen so that nothing moves under the operator. */
  gone: boolean;
  /** Arrived while the order was held: shown at the end. */
  added: boolean;
}

/**
 * The rows to show. While held (pointer, focus or a form in the list), no row changes place:
 * the known ones are updated where they are and the new ones are appended.
 */
export function arrange(previous: readonly Row[], open: readonly Alarm[], held: boolean): Row[] {
  if (!held || previous.length === 0) {
    return [...open].sort(compareAlarms).map((alarm) => ({ alarm, gone: false, added: false }));
  }
  const incoming = new Map(open.map((alarm) => [alarm.id, alarm]));
  const kept = previous.map((row) => {
    const alarm = incoming.get(row.alarm.id);
    incoming.delete(row.alarm.id);
    return alarm ? { ...row, alarm, gone: false } : { ...row, gone: true };
  });
  const added = [...incoming.values()]
    .sort(compareAlarms)
    .map((alarm) => ({ alarm, gone: false, added: true }));
  return [...kept, ...added];
}

export interface Drift {
  added: number;
  /** Highest priority among the added ones. */
  worst: Priority | null;
  gone: number;
  /** The order on screen is not the one of attention. */
  unsorted: boolean;
}

export function drift(rows: readonly Row[]): Drift {
  const added = rows.filter((r) => r.added && !r.gone).map((r) => r.alarm);
  const worst = [...added].sort((a, b) => PRIORITY_RANK[a.priority] - PRIORITY_RANK[b.priority])[0];
  const unsorted = rows.some((row, i) => {
    const next = rows[i + 1];
    return next !== undefined && compareAlarms(row.alarm, next.alarm) > 0;
  });
  return {
    added: added.length,
    worst: worst?.priority ?? null,
    gone: rows.filter((r) => r.gone).length,
    unsorted,
  };
}
