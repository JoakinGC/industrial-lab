import { useRef, type SubmitEvent } from 'react';
import { Notice } from '../design/ui';
import type { Desk } from './context';
import { Detail } from './Detail';
import { formatMoment, formatValue, limit, since, STATE } from './format';
import type { Row } from './order';
import { NameField, PriorityBadge, SilenceForm, StateShape } from './parts';
import type { Alarm } from './types';
import { useAction } from './useAction';

export type Open = 'ack' | 'silence' | 'detail';

function LiveValue({ alarm }: { alarm: Alarm }) {
  const { live } = alarm;
  if (!live) return null;
  if (live.condition === 'UNKNOWN') {
    return (
      <p className="unknown" data-testid="unknown">
        <strong>? Sin dato fiable.</strong> No se sabe si la condición sigue: la alarma se queda
        como estaba.
      </p>
    );
  }
  const bound = limit(alarm);
  return (
    <p className="live">
      {alarm.tag && alarm.type !== 'BAD_QUALITY' && (
        <>
          Ahora <strong className="live-value">{formatValue(live.value, alarm.unit)}</strong>
          {bound && <span className="muted"> ({bound})</span>} ·{' '}
        </>
      )}
      {live.condition === 'MET' ? 'La condición sigue presente' : 'La condición ya no está presente'}
    </p>
  );
}

function AckForm(props: { alarm: Alarm; desk: Desk; onDone: () => void; onCancel: () => void }) {
  const { alarm, desk } = props;
  const action = useAction();
  const comment = desk.drafts.ack[alarm.id] ?? '';
  const done = alarm.acknowledgedBy !== null;
  const submit = (event: SubmitEvent) => {
    event.preventDefault();
    const body = { by: desk.operator.trim(), ...(comment.trim() && { comment: comment.trim() }) };
    void action.run(`/api/alarms/${alarm.id}/acknowledge`, body).then((ok) => {
      if (!ok) return;
      desk.dispatch({ type: 'ack-sent', id: alarm.id });
      props.onDone();
    });
  };
  return (
    <form className="form" aria-label={`Reconocer: ${alarm.message}`} onSubmit={submit}>
      {done && (
        <Notice tone="warn">
          Ya la ha reconocido {alarm.acknowledgedBy}. Lo que has escrito sigue aquí.
        </Notice>
      )}
      <div className="form-fields">
        <NameField desk={desk} required autoFocus={desk.operator === ''} />
        <label className="field wide">
          Comentario (opcional)
          <input
            value={comment}
            maxLength={500}
            autoFocus={desk.operator !== ''}
            onChange={(e) => desk.dispatch({ type: 'ack', id: alarm.id, comment: e.target.value })}
          />
        </label>
      </div>
      {action.error && <Notice tone="alarm">{action.error}</Notice>}
      <div className="row">
        <button
          type="submit"
          className="btn btn-primary"
          disabled={!desk.connected || action.pending || done}
        >
          Confirmar reconocimiento
        </button>
        <button type="button" className="btn" onClick={props.onCancel}>
          Cancelar
        </button>
      </div>
    </form>
  );
}

interface Props {
  row: Row;
  desk: Desk;
  open: Open | null;
  onOpen: (id: number, open: Open | null) => void;
}

export function AlarmRow({ row, desk, open, onOpen }: Props) {
  const { alarm, gone } = row;
  const item = useRef<HTMLLIElement>(null);
  const silencedUntil = alarm.live?.silencedUntil;
  const toggle = (what: Open) => onOpen(alarm.id, open === what ? null : what);
  // The form goes away: the focus stays on its alarm, not at the start of the page.
  const close = () => {
    onOpen(alarm.id, null);
    item.current?.focus();
  };
  const unacked = !gone && (alarm.state === 'ACTIVE_UNACKED' || alarm.state === 'NORMAL_UNACKED');
  const state = gone ? 'CLOSED' : alarm.state;
  const name = `${alarm.message} (alarma ${alarm.id})`;

  return (
    <li
      ref={item}
      tabIndex={-1}
      className={`alarm state-${state}`}
      data-testid={`alarm-${alarm.ruleId}`}
      data-state={state}
    >
      <div className="alarm-state">
        <StateShape state={state} />
        <span>{gone ? 'Ya no está abierta' : STATE[alarm.state]}</span>
      </div>
      <div className="alarm-main">
        <div className="row">
          <PriorityBadge priority={alarm.priority} />
          {row.added && <span className="tag-new">Nueva</span>}
          <h3>{alarm.message}</h3>
        </div>
        <div className="alarm-facts">
          <p className="small">
            <strong title={formatMoment(alarm.raisedAt, desk.now)}>
              desde hace {since(alarm.raisedAt, desk.now)}
            </strong>
            {alarm.occurrences > 1 && <strong> · ×{alarm.occurrences} veces</strong>}
            <span className="muted"> · {alarm.tag ?? alarm.ruleId}</span>
          </p>
          {!gone && <LiveValue alarm={alarm} />}
        </div>
        {alarm.acknowledgedBy && alarm.acknowledgedAt && (
          <p className="small">
            Reconocida por <strong>{alarm.acknowledgedBy}</strong> hace{' '}
            {since(alarm.acknowledgedAt, desk.now)}
            {alarm.acknowledgedComment && `: «${alarm.acknowledgedComment}»`}
          </p>
        )}
        {(silencedUntil ?? alarm.escalatedAt) && (
          <p className="row small">
            {silencedUntil && (
              <span className="flag">⊘ Silenciada hasta {formatMoment(silencedUntil, desk.now)}</span>
            )}
            {alarm.escalatedAt && <span className="flag">⇧ Escalada</span>}
          </p>
        )}
      </div>
      <div className="alarm-actions">
        {(unacked || open === 'ack') && (
          <button
            type="button"
            className="btn btn-primary"
            disabled={!desk.connected}
            aria-expanded={open === 'ack'}
            aria-label={`Reconocer: ${name}`}
            onClick={() => toggle('ack')}
          >
            Reconocer
          </button>
        )}
        <button
          type="button"
          className="btn"
          disabled={!desk.connected}
          aria-expanded={open === 'silence'}
          aria-label={`Silenciar la regla de: ${name}`}
          onClick={() => toggle('silence')}
        >
          Silenciar
        </button>
        <button
          type="button"
          className="btn"
          aria-expanded={open === 'detail'}
          aria-label={`Detalle: ${name}`}
          onClick={() => toggle('detail')}
        >
          Detalle
        </button>
      </div>
      {open && (
        <div className="alarm-open">
          {open === 'ack' && <AckForm alarm={alarm} desk={desk} onDone={close} onCancel={close} />}
          {open === 'silence' && (
            <SilenceForm desk={desk} ruleId={alarm.ruleId} message={alarm.message} onDone={close} />
          )}
          {open === 'detail' && <Detail id={alarm.id} now={desk.now} />}
        </div>
      )}
    </li>
  );
}
