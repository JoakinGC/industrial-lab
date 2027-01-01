import { useId, type SubmitEvent } from 'react';
import { Notice } from '../design/ui';
import type { Desk } from './context';
import { NEW_SILENCE } from './drafts';
import { PRIORITY } from './format';
import type { AlarmState, Page, Priority } from './types';
import { useAction } from './useAction';

const BARS: Record<Priority, string> = { CRITICAL: '▮▮▮▮', HIGH: '▮▮▮▯', MEDIUM: '▮▮▯▯', LOW: '▮▯▯▯' };

export function PriorityBadge({ priority }: { priority: Priority }) {
  return (
    <span className={`priority priority-${priority}`}>
      <span aria-hidden="true">{BARS[priority]}</span>
      {PRIORITY[priority]}
    </span>
  );
}

/** A different shape for each state, so that it does not depend on colour. */
export function StateShape({ state }: { state: AlarmState }) {
  return (
    <svg className={`shape shape-${state}`} viewBox="0 0 20 20" width="20" height="20" aria-hidden="true">
      {state === 'ACTIVE_UNACKED' && (
        <>
          <path d="M10 1 19.5 18H.5Z" />
          <path className="shape-mark" d="M9 7h2v5H9zM9 14h2v2H9z" />
        </>
      )}
      {state === 'NORMAL_UNACKED' && <circle cx="10" cy="10" r="8" />}
      {state === 'ACTIVE_ACKED' && (
        <>
          <rect x="2" y="2" width="16" height="16" />
          <path className="shape-mark" d="m5 10 3.5 3.5L15 7l-1.5-1.5-5 5L6.5 8.5Z" />
        </>
      )}
      {state === 'CLOSED' && <path d="M4 10h12" />}
    </svg>
  );
}

export function NameField(props: { desk: Desk; required?: boolean; autoFocus?: boolean }) {
  return (
    <label className="field">
      Tu nombre
      <input
        value={props.desk.operator}
        maxLength={80}
        required={props.required}
        autoFocus={props.autoFocus}
        autoComplete="nickname"
        onChange={(e) => props.desk.setOperator(e.target.value)}
      />
    </label>
  );
}

const DURATIONS = [
  ['15', '15 minutos'],
  ['30', '30 minutos'],
  ['60', '1 hora'],
  ['240', '4 horas'],
  ['480', '8 horas'],
  ['1440', '24 horas'],
] as const;

export function SilenceForm(props: { desk: Desk; ruleId: string; message: string; onDone: () => void }) {
  const { desk, ruleId } = props;
  const draft = desk.drafts.silence[ruleId] ?? NEW_SILENCE;
  const action = useAction();
  const hint = useId();
  const change = (over: Partial<typeof draft>) =>
    desk.dispatch({ type: 'silence', ruleId, draft: { ...draft, ...over } });
  const submit = (event: SubmitEvent) => {
    event.preventDefault();
    void action
      .run('/api/silences', {
        ruleId,
        durationMinutes: Number(draft.minutes),
        reason: draft.reason.trim(),
        by: desk.operator.trim(),
      })
      .then((done) => {
        if (!done) return;
        desk.dispatch({ type: 'silence-sent', ruleId });
        props.onDone();
      });
  };
  return (
    <form className="form" aria-label={`Silenciar: ${props.message}`} onSubmit={submit}>
      <p className="small" id={hint}>
        Mientras dure, la regla no avisa; sus alarmas se siguen registrando y viendo aquí.
      </p>
      <div className="form-fields">
        <NameField desk={desk} required />
        <label className="field">
          Duración
          <select value={draft.minutes} onChange={(e) => change({ minutes: e.target.value })}>
            {DURATIONS.map(([value, label]) => (
              <option key={value} value={value}>
                {label}
              </option>
            ))}
          </select>
        </label>
        <label className="field wide">
          Motivo
          <input
            value={draft.reason}
            required
            maxLength={500}
            aria-describedby={hint}
            onChange={(e) => change({ reason: e.target.value })}
          />
        </label>
      </div>
      {action.error && <Notice tone="alarm">{action.error}</Notice>}
      <div className="row">
        <button type="submit" className="btn btn-primary" disabled={!desk.connected || action.pending}>
          Confirmar silencio
        </button>
        <button type="button" className="btn" onClick={props.onDone}>
          Cancelar
        </button>
      </div>
    </form>
  );
}

export function Pager<T>(props: { page: Page<T>; onPage: (page: number) => void }) {
  const { page, size, total } = props.page;
  const pages = Math.max(1, Math.ceil(total / size));
  return (
    <nav className="row pager" aria-label="Paginación">
      <button type="button" className="btn" disabled={page === 0} onClick={() => props.onPage(page - 1)}>
        Anterior
      </button>
      <span className="small" role="status">
        Página {page + 1} de {pages} · {total} en total
      </span>
      <button
        type="button"
        className="btn"
        disabled={page + 1 >= pages}
        onClick={() => props.onPage(page + 1)}
      >
        Siguiente
      </button>
    </nav>
  );
}

export function Loading(props: { error: string | null; loading: boolean; what: string }) {
  if (props.error) {
    return (
      <Notice tone="alarm">
        No se pudo cargar {props.what}: <span data-testid="api-error">{props.error}</span>
      </Notice>
    );
  }
  return props.loading ? <p role="status">Cargando {props.what}…</p> : null;
}
