import type { TagValue } from './types';

export const formatCount = (n: number) => n.toLocaleString('es-ES');

export function formatValue(value: TagValue): string {
  if (value === null) return '—';
  if (typeof value === 'boolean') return value ? 'Sí' : 'No';
  if (typeof value === 'number') return value.toLocaleString('es-ES', { maximumFractionDigits: 2 });
  return typeof value === 'string' ? value : JSON.stringify(value);
}

export function formatBytes(bytes: number): string {
  const units = ['B', 'KB', 'MB', 'GB'];
  let value = bytes;
  let unit = 0;
  while (value >= 1024 && unit < units.length - 1) {
    value /= 1024;
    unit += 1;
  }
  const digits = unit === 0 || value >= 100 ? 0 : 1;
  return `${value.toLocaleString('es-ES', { maximumFractionDigits: digits })} ${units[unit] ?? 'B'}`;
}

/** Share of the buffer in use; a little is never shown as nothing. */
export function formatShare(part: number, whole: number): string {
  if (part <= 0 || whole <= 0) return '0 %';
  const percent = (part / whole) * 100;
  if (percent < 0.1) return '< 0,1 %';
  return `${percent.toLocaleString('es-ES', { maximumFractionDigits: 1 })} %`;
}

export function formatDuration(ms: number): string {
  const seconds = Math.max(0, Math.floor(ms / 1000));
  if (seconds < 60) return `${seconds} s`;
  const minutes = Math.floor(seconds / 60);
  if (minutes < 60) return `${minutes} min ${seconds % 60} s`;
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return `${hours} h ${minutes % 60} min`;
  return `${Math.floor(hours / 24)} d ${hours % 24} h`;
}

export const formatTime = (at: string | number) => new Date(at).toLocaleTimeString('es-ES');

/** Time of day, with the date when it is not the reference day. */
export function formatMoment(at: string, reference: string): string {
  const date = new Date(at);
  return date.toDateString() === new Date(reference).toDateString()
    ? formatTime(at)
    : date.toLocaleString('es-ES');
}
