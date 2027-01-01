import { useState } from 'react';
import { Notice, Panel } from '../design/ui';
import type { Desk } from './context';
import { formatMoment, since } from './format';
import { Loading, NameField, Pager, SilenceForm } from './parts';
import type { Page, Rule, Silence } from './types';
import { useAction } from './useAction';
import { useResource } from './useResource';

export function Silences(props: {
  desk: Desk;
  active: readonly Silence[];
  rules: readonly Rule[];
  message: (ruleId: string) => string;
}) {
  const { desk, active, message } = props;
  const [ruleId, setRuleId] = useState('');
  const [page, setPage] = useState(0);
  const ending = useAction();
  const past = useResource<Page<Silence>>(`/api/silences?page=${page}&size=10`, 5000);
  const end = (silence: Silence) =>
    void ending.run(`/api/silences/${silence.id}/end`, { by: desk.operator.trim() }).then(past.reload);

  return (
    <>
      <Panel title="Silencios vigentes">
        <div className="stack">
          {active.length === 0 ? (
            <p className="muted">Ninguna regla está silenciada.</p>
          ) : (
            <>
              <div className="form-fields">
                <NameField desk={desk} />
              </div>
              {!desk.operator.trim() && <p className="small">Escribe tu nombre para terminar un silencio.</p>}
              <ul className="list">
                {active.map((s) => (
                  <li key={s.id} className="record" data-testid={`silence-${s.ruleId}`}>
                    <h3>⊘ {message(s.ruleId)}</h3>
                    <p className="small">
                      Hasta {formatMoment(s.expiresAt, desk.now)} (quedan {since(desk.now, s.expiresAt)}) ·{' '}
                      {s.createdBy}: «{s.reason}»
                    </p>
                    <button
                      type="button"
                      className="btn record-action"
                      disabled={!desk.connected || ending.pending || !desk.operator.trim()}
                      aria-label={`Terminar el silencio de ${message(s.ruleId)}`}
                      onClick={() => end(s)}
                    >
                      Terminar ya
                    </button>
                  </li>
                ))}
              </ul>
            </>
          )}
          {ending.error && (
            <Notice tone="alarm" onDismiss={ending.dismiss}>
              {ending.error}
            </Notice>
          )}
        </div>
      </Panel>
      <Panel title="Silenciar una regla">
        <div className="stack">
          <label className="field">
            Regla
            <select value={ruleId} onChange={(e) => setRuleId(e.target.value)}>
              <option value="">Elige una regla…</option>
              {props.rules.map((r) => (
                <option key={r.id} value={r.id}>
                  {r.message} ({r.id})
                </option>
              ))}
            </select>
          </label>
          {ruleId && (
            <SilenceForm
              key={ruleId}
              desk={desk}
              ruleId={ruleId}
              message={message(ruleId)}
              onDone={() => {
                setRuleId('');
                past.reload();
              }}
            />
          )}
        </div>
      </Panel>
      <Panel title="Todos los silencios">
        <div className="stack">
          <Loading what="los silencios" error={past.error} loading={past.loading} />
          {past.data && past.data.total === 0 && <p className="muted">Todavía no ha habido ninguno.</p>}
          {past.data && past.data.total > 0 && (
            <>
              <ul className="list small">
                {past.data.items.map((s) => (
                  <li key={s.id}>
                    <strong>{message(s.ruleId)}</strong> · {formatMoment(s.createdAt, desk.now)} por{' '}
                    {s.createdBy}: «{s.reason}» ·{' '}
                    {s.endedAt
                      ? `terminado ${formatMoment(s.endedAt, desk.now)}${s.endedBy ? ` por ${s.endedBy}` : ''}`
                      : Date.parse(s.expiresAt) <= Date.parse(desk.now)
                        ? `caducó ${formatMoment(s.expiresAt, desk.now)}`
                        : 'vigente'}
                  </li>
                ))}
              </ul>
              <Pager page={past.data} onPage={setPage} />
            </>
          )}
        </div>
      </Panel>
    </>
  );
}
