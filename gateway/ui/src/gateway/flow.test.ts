import { describe, expect, it } from 'vitest';
import { errorState, verdict } from './flow';
import { status, tag } from './testStatus';
import type { Problem } from './types';

const down = { status: 'DOWN' } as const;
const problem = (source: Problem['source']): Problem => ({
  source,
  message: 'x',
  timestamp: '2026-01-01T10:01:00Z',
});

describe('verdict', () => {
  it('says that data arrives when everything works', () => {
    expect(verdict(status(), 'steady')).toMatchObject({ tone: 'ok' });
  });

  it('puts the broken link first', () => {
    expect(verdict(status({}, down, 3), 'growing').title).toContain('no están llegando');
    expect(verdict(status({}, down, 1), 'growing').detail).toContain('1 mensaje pendiente');
    expect(verdict(status(down), 'steady').title).toContain('planta');
    expect(verdict(status(down, down), 'steady').title).toContain('nada');
  });

  it('tells a backlog being sent from one that stays', () => {
    expect(verdict(status({}, {}, 500), 'draining').title).toContain('retraso');
    expect(verdict(status({}, {}, 500), 'steady').title).toContain('acumulando');
    expect(verdict(status({}, {}, 4), 'steady').tone).toBe('ok');
  });

  it('warns about values that are not good', () => {
    const bad = { ...status(), tags: [tag(), tag({ quality: 'BAD', value: null })] };
    expect(verdict(bad, 'steady')).toMatchObject({ tone: 'warn', detail: expect.stringContaining('1 de 2') as string });
  });
});

describe('errorState', () => {
  it('holds while its link is down and is history afterwards', () => {
    expect(errorState(problem('MQTT'), status({}, down), 'growing')).toBe('current');
    expect(errorState(problem('MQTT'), status(), 'steady')).toBe('resolved');
    expect(errorState(problem('OPCUA'), status({}, down), 'steady')).toBe('resolved');
  });

  it('holds when the broker is up but the backlog stays', () => {
    expect(errorState(problem('MQTT'), status({}, {}, 900), 'growing')).toBe('current');
    expect(errorState(problem('MQTT'), status({}, {}, 900), 'draining')).toBe('resolved');
  });

  it('does not claim to know about the disk', () => {
    expect(errorState(problem('BUFFER'), status(), 'steady')).toBe('unknown');
  });
});
