import { useState } from 'react';
import { Panel, Status } from '../design/ui';
import type { Desk } from './context';
import { CONDITION, formatDuration, formatMoment, ruleCondition } from './format';
import { Loading, PriorityBadge, SilenceForm } from './parts';
import type { Rule } from './types';
import type { Resource } from './useResource';

export function Rules({ desk, rules }: { desk: Desk; rules: Resource<Rule[]> }) {
  const [open, setOpen] = useState<string | null>(null);
  return (
    <Panel title="Reglas configuradas">
      <Loading what="las reglas" error={rules.error} loading={rules.loading} />
      {rules.data?.length === 0 && <p className="muted">No hay reglas configuradas.</p>}
      <ul className="list">
        {rules.data?.map((r) => (
          <li key={r.id} className="record" data-testid={`rule-${r.id}`}>
            <div className="row">
              <PriorityBadge priority={r.priority} />
              <h3>{r.message}</h3>
            </div>
            <p className="small">
              <code>{ruleCondition(r)}</code>
            </p>
            <p className="small muted">
              {r.id} · activa tras {formatDuration(r.activationDelayMs)} · normaliza tras{' '}
              {formatDuration(r.normalizationDelayMs)}
              {r.hysteresis ? ` · histéresis ${r.hysteresis.toLocaleString('es-ES')}` : ''} ·{' '}
              {r.escalateAfterMs ? `escala a los ${formatDuration(r.escalateAfterMs)}` : 'no escala'}
            </p>
            <p className="row small">
              <Status tone={r.condition === 'MET' ? 'alarm' : r.condition === 'UNKNOWN' ? 'warn' : 'neutral'}>
                {CONDITION[r.condition]}
              </Status>
              {r.alarmId !== null && <Status tone="alarm">Alarma abierta</Status>}
              {r.pendingSince && <span>esperando el retardo desde {formatMoment(r.pendingSince, desk.now)}</span>}
              {r.silence && (
                <span className="flag">⊘ Silenciada hasta {formatMoment(r.silence.expiresAt, desk.now)}</span>
              )}
            </p>
            <button
              type="button"
              className="btn record-action"
              disabled={!desk.connected}
              aria-expanded={open === r.id}
              aria-label={`Silenciar la regla ${r.id}`}
              onClick={() => setOpen(open === r.id ? null : r.id)}
            >
              Silenciar
            </button>
            {open === r.id && (
              <SilenceForm
                desk={desk}
                ruleId={r.id}
                message={r.message}
                onDone={() => {
                  setOpen(null);
                  rules.reload();
                }}
              />
            )}
          </li>
        ))}
      </ul>
    </Panel>
  );
}
