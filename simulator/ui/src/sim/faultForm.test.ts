import { describe, expect, it } from 'vitest';
import {
  buildRequest,
  describeFault,
  FAULTS,
  faultSpec,
  initialValues,
  remainingMs,
  visibleParams,
} from './faultForm';
import { T0 } from './testState';

const values = (type: Parameters<typeof faultSpec>[0], patch = {}) => ({
  ...initialValues(faultSpec(type)),
  ...patch,
});

describe('fault forms', () => {
  it('cover the seven fault types', () => {
    expect(FAULTS.map((f) => f.type).sort()).toEqual([
      'ALARM_FLOOD',
      'BAD_QUALITY',
      'CONNECTION_DROP',
      'DELAY',
      'PUMP_TRIP',
      'SENSOR_FREEZE',
      'SENSOR_NOISE',
    ]);
  });

  it('send only type and target when nothing else is filled in', () => {
    expect(buildRequest('BAD_QUALITY', values('BAD_QUALITY'))).toEqual({
      ok: true,
      request: { type: 'BAD_QUALITY', target: '*' },
    });
  });

  it('accept a decimal comma and include the duration', () => {
    const result = buildRequest(
      'SENSOR_NOISE',
      values('SENSOR_NOISE', { duration: '30', params: { stdDev: '1,5' } }),
    );
    expect(result).toEqual({
      ok: true,
      request: {
        type: 'SENSOR_NOISE',
        target: '*',
        durationSeconds: 30,
        parameters: { stdDev: 1.5 },
      },
    });
  });

  it('require delayMs', () => {
    const result = buildRequest('DELAY', values('DELAY', { params: { delayMs: '' } }));
    expect(result).toEqual({ ok: false, errors: { delayMs: 'Obligatorio.' } });
  });

  it.each(['0', '-1', '86401', 'diez', '1e3'])('reject the duration %s', (duration) => {
    expect(buildRequest('BAD_QUALITY', values('BAD_QUALITY', { duration })).ok).toBe(false);
  });

  it('only offer threshold and amplitude for a single tag, and drop them for all', () => {
    const spec = faultSpec('ALARM_FLOOD');
    expect(visibleParams(spec, '*').map((p) => p.name)).toEqual(['periodMs']);
    const result = buildRequest(
      'ALARM_FLOOD',
      values('ALARM_FLOOD', { params: { threshold: '80', periodMs: '400' } }),
    );
    expect(result).toEqual({
      ok: true,
      request: { type: 'ALARM_FLOOD', target: '*', parameters: { periodMs: 400 } },
    });
  });

  it('do not offer boolean tags to numeric faults', () => {
    expect(faultSpec('SENSOR_NOISE').targets).not.toContain('PumpStation1.AutoMode');
    expect(faultSpec('SENSOR_FREEZE').targets).toContain('PumpStation1.AutoMode');
  });

  it('describe an active fault and count down by the server clock', () => {
    const fault = {
      id: 'f1',
      type: 'DELAY' as const,
      target: 'PumpStation1.Tank.Level',
      parameters: { delayMs: 500 },
      startedAt: T0,
      expiresAt: '2030-01-01T10:00:10.000Z',
    };
    expect(describeFault(fault)).toBe('Nivel del depósito · retraso (ms): 500');
    expect(remainingMs(fault, '2030-01-01T10:00:04.000Z')).toBe(6000);
    expect(remainingMs(fault, '2030-01-01T10:01:00.000Z')).toBe(0);
    expect(remainingMs({ ...fault, expiresAt: null }, T0)).toBeNull();
  });
});
