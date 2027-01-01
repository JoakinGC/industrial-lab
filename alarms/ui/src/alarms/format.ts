import type { Alarm, AlarmEvent, AlarmState, Condition, NoticeStatus, Priority, Rule, Value } from './types';

export const PRIORITY: Record<Priority, string> = {
  CRITICAL: 'Crítica',
  HIGH: 'Alta',
  MEDIUM: 'Media',
  LOW: 'Baja',
};
export const PRIORITIES: Priority[] = ['CRITICAL', 'HIGH', 'MEDIUM', 'LOW'];

export const STATE: Record<AlarmState, string> = {
  ACTIVE_UNACKED: 'Activa sin reconocer',
  NORMAL_UNACKED: 'Normalizada sin reconocer',
  ACTIVE_ACKED: 'Activa reconocida',
  CLOSED: 'Cerrada',
};

export const EVENT: Record<AlarmEvent['type'], string> = {
  RAISED: 'Activada',
  REACTIVATED: 'Activada de nuevo',
  NORMALIZED: 'Vuelta a la normalidad',
  ACKNOWLEDGED: 'Reconocida',
  NOTIFIED: 'Avisada',
  ESCALATED: 'Escalada',
};

export const NOTICE_STATUS: Record<NoticeStatus, string> = {
  PENDING: 'Pendiente',
  HELD: 'Esperando resumen',
  GROUPED: 'En un resumen',
  DELIVERED: 'Entregado',
  FAILED: 'Fallido',
};

export const CONDITION: Record<Condition, string> = {
  MET: 'Condición presente',
  NOT_MET: 'Condición no presente',
  UNKNOWN: 'Sin dato fiable',
};

export function formatValue(value: Value, unit: string | null = null): string {
  if (value === null) return '—';
  const text =
    typeof value === 'boolean'
      ? value
        ? 'Sí'
        : 'No'
      : typeof value === 'number'
        ? value.toLocaleString('es-ES', { maximumFractionDigits: 2 })
        : typeof value === 'string'
          ? value
          : JSON.stringify(value);
  return unit ? `${text} ${unit}` : text;
}

/** Coarse on purpose: two units are enough to decide. */
export function formatDuration(ms: number): string {
  const seconds = Math.max(0, Math.floor(ms / 1000));
  if (seconds < 60) return `${seconds} s`;
  const minutes = Math.floor(seconds / 60);
  if (minutes < 60) return seconds % 60 ? `${minutes} min ${seconds % 60} s` : `${minutes} min`;
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return minutes % 60 ? `${hours} h ${minutes % 60} min` : `${hours} h`;
  const days = Math.floor(hours / 24);
  return hours % 24 ? `${days} d ${hours % 24} h` : `${days} d`;
}

export const since = (at: string, now: string) => formatDuration(Date.parse(now) - Date.parse(at));

/** Time of day, with the date when it is not the reference day. */
export function formatMoment(at: string, reference: string): string {
  const date = new Date(at);
  return date.toDateString() === new Date(reference).toDateString()
    ? date.toLocaleTimeString('es-ES')
    : date.toLocaleString('es-ES');
}

/** What makes the rule raise its alarm, in words. */
export function ruleCondition(rule: Rule): string {
  const tag = rule.tag ?? '';
  const only = rule.onlyWhile
    ? `, solo mientras ${rule.onlyWhile.tag} = ${formatValue(rule.onlyWhile.value)}`
    : '';
  switch (rule.type) {
    case 'HIGH':
      return `${tag} ≥ ${formatValue(rule.threshold, rule.unit)}${only}`;
    case 'LOW':
      return `${tag} ≤ ${formatValue(rule.threshold, rule.unit)}${only}`;
    case 'BOOLEAN':
      return `${tag} = ${formatValue(rule.activeWhen)}${only}`;
    case 'BAD_QUALITY':
      return `${tag} sin calidad buena`;
    case 'NO_COMMUNICATION':
      return 'Sin comunicación con la planta';
  }
}

export function limit(alarm: Alarm): string | null {
  if (alarm.threshold === null) return null;
  return `límite ${alarm.type === 'LOW' ? '≤' : '≥'} ${formatValue(alarm.threshold, alarm.unit)}`;
}
