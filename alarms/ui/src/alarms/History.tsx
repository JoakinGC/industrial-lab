import { useState } from 'react';
import { Panel } from '../design/ui';
import { Detail } from './Detail';
import { historyUrl, NO_HISTORY_FILTER, toggle, type HistoryFilter } from './filter';
import { formatMoment, formatValue, PRIORITIES, PRIORITY, since, STATE } from './format';
import { Loading, Pager, PriorityBadge, StateShape } from './parts';
import type { Alarm, AlarmState, Page, Rule } from './types';
import { useResource } from './useResource';

const STATES: AlarmState[] = ['ACTIVE_UNACKED', 'NORMAL_UNACKED', 'ACTIVE_ACKED', 'CLOSED'];

function Choices<T extends string>(props: {
  legend: string;
  options: readonly T[];
  labels: Record<T, string>;
  chosen: string[];
  onToggle: (option: T) => void;
}) {
  return (
    <fieldset className="choices">
      <legend>{props.legend}</legend>
      {props.options.map((o) => (
        <label key={o}>
          <input type="checkbox" checked={props.chosen.includes(o)} onChange={() => props.onToggle(o)} />
          {props.labels[o]}
        </label>
      ))}
    </fieldset>
  );
}

export function History(props: { rules: readonly Rule[]; tags: readonly string[]; now: string }) {
  const [filter, setFilter] = useState<HistoryFilter>(NO_HISTORY_FILTER);
  const [page, setPage] = useState(0);
  const [open, setOpen] = useState<number | null>(null);
  const { data, error, loading, reload } = useResource<Page<Alarm>>(historyUrl(filter, page));
  const change = (over: Partial<HistoryFilter>) => {
    setFilter((f) => ({ ...f, ...over }));
    setPage(0);
  };

  return (
    <Panel
      title="Historial"
      aside={
        <button type="button" className="btn" onClick={reload}>
          Actualizar
        </button>
      }
    >
      <div className="stack">
        <form className="history-filters" aria-label="Filtros del historial" onSubmit={(e) => e.preventDefault()}>
          <Choices
            legend="Estado"
            options={STATES}
            labels={STATE}
            chosen={filter.states}
            onToggle={(s) => change({ states: toggle(filter.states, s) })}
          />
          <Choices
            legend="Prioridad"
            options={PRIORITIES}
            labels={PRIORITY}
            chosen={filter.priorities}
            onToggle={(p) => change({ priorities: toggle(filter.priorities, p) })}
          />
          <div className="form-fields">
            <label className="field">
              Regla
              <select value={filter.ruleId} onChange={(e) => change({ ruleId: e.target.value })}>
                <option value="">Todas</option>
                {props.rules.map((r) => (
                  <option key={r.id} value={r.id}>
                    {r.id}
                  </option>
                ))}
              </select>
            </label>
            <label className="field">
              Etiqueta
              <select value={filter.tag} onChange={(e) => change({ tag: e.target.value })}>
                <option value="">Todas</option>
                {props.tags.map((t) => (
                  <option key={t} value={t}>
                    {t}
                  </option>
                ))}
              </select>
            </label>
            <label className="field">
              Activada desde
              <input type="datetime-local" value={filter.from} onChange={(e) => change({ from: e.target.value })} />
            </label>
            <label className="field">
              Activada antes de
              <input type="datetime-local" value={filter.to} onChange={(e) => change({ to: e.target.value })} />
            </label>
          </div>
          <div>
            <button type="button" className="btn" onClick={() => change(NO_HISTORY_FILTER)}>
              Quitar filtros
            </button>
          </div>
        </form>
        <Loading what="el historial" error={error} loading={loading} />
        {data && data.items.length === 0 && <p className="muted">No hay alarmas con estos filtros.</p>}
        {data && data.items.length > 0 && (
          <>
            <ul className="list" data-testid="history">
              {data.items.map((a) => (
                <li key={a.id} className="record">
                  <div className="row">
                    <PriorityBadge priority={a.priority} />
                    <h3>{a.message}</h3>
                  </div>
                  <p className="row small">
                    <StateShape state={a.state} />
                    <strong>{STATE[a.state]}</strong>
                    <span>activada {formatMoment(a.raisedAt, props.now)}</span>
                    {a.closedAt && (
                      <span>
                        cerrada {formatMoment(a.closedAt, props.now)} (abierta {since(a.raisedAt, a.closedAt)})
                      </span>
                    )}
                    {a.occurrences > 1 && <span>×{a.occurrences} veces</span>}
                    {a.acknowledgedBy && <span>reconocida por {a.acknowledgedBy}</span>}
                  </p>
                  <p className="small muted">
                    {a.tag ?? a.ruleId}
                    {a.raisedValue !== null && ` · valor al activarse ${formatValue(a.raisedValue, a.unit)}`}
                    {a.acknowledgedComment && ` · «${a.acknowledgedComment}»`}
                  </p>
                  <button
                    type="button"
                    className="btn record-action"
                    aria-expanded={open === a.id}
                    aria-label={`Detalle: ${a.message} (alarma ${a.id})`}
                    onClick={() => setOpen(open === a.id ? null : a.id)}
                  >
                    Detalle
                  </button>
                  {open === a.id && <Detail id={a.id} now={props.now} />}
                </li>
              ))}
            </ul>
            <Pager page={data} onPage={setPage} />
          </>
        )}
      </div>
    </Panel>
  );
}
