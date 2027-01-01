import { useCallback, useEffect, useRef, useState, type FocusEvent } from 'react';
import { Status } from '../design/ui';
import { AlarmRow, type Open } from './AlarmRow';
import type { Desk } from './context';
import { matches, NO_FILTER, type AlarmFilter } from './filter';
import { PRIORITIES, PRIORITY, STATE } from './format';
import { arrange, drift, type Row } from './order';
import { StateShape } from './parts';
import type { Alarm, OpenState, Priority } from './types';

export interface Expanded {
  id: number;
  open: Open;
}

/** Rows that stay put while the operator is working on them. */
function useStableRows(alarms: readonly Alarm[], touched: boolean, openId: number | null) {
  const [sortRequest, setSortRequest] = useState(0);
  const [memo, setMemo] = useState<{
    alarms: readonly Alarm[];
    held: boolean;
    sortRequest: number;
    rows: Row[];
  }>(() => ({ alarms, held: false, sortRequest, rows: arrange([], alarms, false) }));
  // A form open on a row holds the order, but not one whose row is not there any more.
  const held = touched || memo.rows.some((row) => row.alarm.id === openId);
  if (memo.alarms !== alarms || memo.held !== held || memo.sortRequest !== sortRequest) {
    const rows = arrange(memo.rows, alarms, held && memo.sortRequest === sortRequest);
    setMemo({ alarms, held, sortRequest, rows });
  }
  return { rows: memo.rows, sort: () => setSortRequest((n) => n + 1) };
}

/**
 * Letting go of the list sorts it and can change the height of the page. A click elsewhere takes
 * the focus away when the button goes down: waiting until it is up, the click lands where aimed.
 */
function useReleaseAfterClick() {
  const pressed = useRef(false);
  useEffect(() => {
    const down = () => (pressed.current = true);
    const up = () => (pressed.current = false);
    window.addEventListener('pointerdown', down, true);
    window.addEventListener('pointerup', up, true);
    window.addEventListener('pointercancel', up, true);
    return () => {
      window.removeEventListener('pointerdown', down, true);
      window.removeEventListener('pointerup', up, true);
      window.removeEventListener('pointercancel', up, true);
    };
  }, []);
  return useCallback((release: () => void) => {
    if (!pressed.current) release();
    // The click follows the pointerup at once, before this timer.
    else window.addEventListener('pointerup', () => setTimeout(release), { once: true });
  }, []);
}

const STATES: OpenState[] = ['ACTIVE_UNACKED', 'NORMAL_UNACKED', 'ACTIVE_ACKED'];

export function AlarmList(props: {
  alarms: readonly Alarm[];
  desk: Desk;
  expanded: Expanded | null;
  onExpand: (expanded: Expanded | null) => void;
}) {
  const { alarms, desk, expanded, onExpand } = props;
  const [filter, setFilter] = useState<AlarmFilter>(NO_FILTER);
  const [pointer, setPointer] = useState(false);
  const [focus, setFocus] = useState(false);
  const { rows, sort } = useStableRows(alarms, pointer || focus, expanded?.id ?? null);
  const shown = rows.filter((r) => matches(r.alarm, filter));
  const { added, worst, gone, unsorted } = drift(rows);
  const drifted = added > 0 || gone > 0 || unsorted;
  const onOpen = useCallback(
    (id: number, what: Open | null) => onExpand(what ? { id, open: what } : null),
    [onExpand],
  );

  const release = useReleaseAfterClick();
  const blur = (event: FocusEvent) => {
    if (!event.currentTarget.contains(event.relatedTarget)) release(() => setFocus(false));
  };

  return (
    <div className="stack">
      <div className="counts" role="group" aria-label="Filtrar por estado">
        {STATES.map((state) => (
          <button
            key={state}
            type="button"
            className="btn count"
            aria-pressed={filter.state === state}
            data-testid={`count-${state}`}
            onClick={() => setFilter((f) => ({ ...f, state: f.state === state ? '' : state }))}
          >
            <StateShape state={state} />
            <span className="count-number">{alarms.filter((a) => a.state === state).length}</span>
            <span>{STATE[state]}</span>
          </button>
        ))}
      </div>
      <div className="filters">
        <label className="field">
          Buscar
          <input
            type="search"
            value={filter.query}
            placeholder="mensaje, etiqueta o regla"
            onChange={(e) => setFilter((f) => ({ ...f, query: e.target.value }))}
          />
        </label>
        <label className="field narrow">
          Prioridad
          <select
            value={filter.priority}
            onChange={(e) => setFilter((f) => ({ ...f, priority: e.target.value as Priority | '' }))}
          >
            <option value="">Todas</option>
            {PRIORITIES.map((p) => (
              <option key={p} value={p}>
                {PRIORITY[p]}
              </option>
            ))}
          </select>
        </label>
        <p className="small muted" role="status">
          {shown.filter((r) => !r.gone).length} de {alarms.length} abiertas
        </p>
      </div>
      <p className="small muted">
        Orden: sin reconocer (activas, luego normalizadas) y después reconocidas; en cada grupo, por
        prioridad y antigüedad.
      </p>
      {alarms.length === 0 && rows.length === 0 ? (
        <div className="all-clear">
          <Status tone="ok">Sin alarmas abiertas</Status>
          <p className="muted">Cuando una regla se cumpla, aparecerá aquí.</p>
        </div>
      ) : shown.length === 0 ? (
        <p className="muted">
          Ninguna alarma abierta coincide con el filtro.{' '}
          <button type="button" className="btn" onClick={() => setFilter(NO_FILTER)}>
            Quitar filtros
          </button>
        </p>
      ) : null}
      <ul
        className="alarms"
        aria-label="Alarmas abiertas"
        onPointerEnter={(e) => e.pointerType === 'mouse' && setPointer(true)}
        onPointerLeave={() => setPointer(false)}
        onFocus={() => setFocus(true)}
        onBlur={blur}
      >
        {shown.map((row) => (
          <AlarmRow
            key={row.alarm.id}
            row={row}
            desk={desk}
            open={expanded?.id === row.alarm.id ? expanded.open : null}
            onOpen={onOpen}
          />
        ))}
      </ul>
      {/* Always takes its place: appearing and going must not move the page. */}
      {alarms.length > 0 && (
        <div className={`held ${drifted ? '' : 'is-idle'}`} data-testid="held">
          <p role="status">
            {added > 0 && worst && (
              <strong>
                {added === 1 ? '1 alarma nueva' : `${added} alarmas nuevas`} al final (la mayor
                prioridad: {PRIORITY[worst]}).{' '}
              </strong>
            )}
            {drifted && 'El orden se mantiene mientras trabajas en la lista.'}
          </p>
          <button
            type="button"
            className="btn"
            onClick={() => {
              setFocus(false);
              sort();
            }}
          >
            Reordenar ahora
          </button>
        </div>
      )}
    </div>
  );
}
