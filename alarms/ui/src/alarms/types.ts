/** Shapes of the alarm API (docs/SPEC.md). */
export type Priority = 'LOW' | 'MEDIUM' | 'HIGH' | 'CRITICAL';
export type AlarmState = 'ACTIVE_UNACKED' | 'ACTIVE_ACKED' | 'NORMAL_UNACKED' | 'CLOSED';
export type OpenState = Exclude<AlarmState, 'CLOSED'>;
export type RuleType = 'HIGH' | 'LOW' | 'BOOLEAN' | 'BAD_QUALITY' | 'NO_COMMUNICATION';
export type Condition = 'MET' | 'NOT_MET' | 'UNKNOWN';
export type ChannelName = 'LOG' | 'WEBHOOK' | 'TELEGRAM';
export type NoticeStatus = 'PENDING' | 'HELD' | 'GROUPED' | 'DELIVERED' | 'FAILED';
export type Value = number | boolean | string | unknown[] | null;

export interface Problem {
  message: string;
  timestamp: string;
}

export interface Live {
  value: Value;
  quality: string | null;
  condition: Condition;
  silencedUntil: string | null;
}

export interface Alarm {
  id: number;
  ruleId: string;
  type: RuleType;
  tag: string | null;
  unit: string | null;
  threshold: number | null;
  priority: Priority;
  message: string;
  state: AlarmState;
  raisedAt: string;
  raisedValue: Value;
  activatedAt: string;
  occurrences: number;
  normalizedAt: string | null;
  acknowledgedAt: string | null;
  acknowledgedBy: string | null;
  acknowledgedComment: string | null;
  closedAt: string | null;
  notifiedAt: string | null;
  escalatedAt: string | null;
  live: Live | null;
}

export interface Silence {
  id: number;
  ruleId: string;
  reason: string;
  createdBy: string;
  createdAt: string;
  expiresAt: string;
  endedAt: string | null;
  endedBy: string | null;
}

export interface Rule {
  id: string;
  type: RuleType;
  tag: string | null;
  unit: string | null;
  threshold: number | null;
  hysteresis: number | null;
  activeWhen: boolean | null;
  onlyWhile: { tag: string; value: Value } | null;
  activationDelayMs: number;
  normalizationDelayMs: number;
  escalateAfterMs: number;
  priority: Priority;
  message: string;
  condition: Condition;
  pendingSince: string | null;
  alarmId: number | null;
  silence: Silence | null;
}

export interface Channel {
  name: ChannelName;
  enabled: boolean;
  disabledReason: string | null;
  target: string | null;
  minPriority: Priority;
  waiting: number;
  failed: number;
  lastDeliveryAt: string | null;
  lastError: Problem | null;
}

export interface Notice {
  id: string | number;
  channel: ChannelName;
  kind: 'RAISED' | 'ESCALATED' | 'SUMMARY';
  priority: Priority;
  status: NoticeStatus;
  alarmId: number | null;
  summaryId: string | number | null;
  text: string;
  createdAt: string;
  attempts: number;
  nextAttemptAt: string | null;
  finishedAt: string | null;
  lastError: string | null;
}

export interface AlarmEvent {
  at: string;
  type: 'RAISED' | 'REACTIVATED' | 'NORMALIZED' | 'ACKNOWLEDGED' | 'NOTIFIED' | 'ESCALATED';
  state: AlarmState;
  value: Value;
  by: string | null;
  detail: string | null;
}

export interface AlarmDetail {
  alarm: Alarm;
  events: AlarmEvent[];
  notices: Notice[];
}

export interface Page<T> {
  items: T[];
  page: number;
  size: number;
  total: number;
}

export interface Status {
  timestamp: string;
  startedAt: string;
  links: {
    OPCUA: {
      status: 'UP' | 'DOWN';
      endpoint: string;
      since: string | null;
      reconnections: number;
      lastError: Problem | null;
    };
  };
  counts: Record<OpenState, number>;
  alarms: Alarm[];
  silences: Silence[];
  channels: Channel[];
  tags: { tag: string }[];
  databaseError: Problem | null;
}
