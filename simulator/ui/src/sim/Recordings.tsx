import { useCallback, useEffect, useState } from 'react';
import { Notice, Panel, Status } from '../design/ui';
import { request } from '../lib/api';
import { formatDuration, formatNumber } from './format';
import type { Recording, SimState } from './types';
import { useAction } from './useAction';

const SPEEDS = [0.5, 1, 2, 5, 10, 50];

export function Recordings({ state, connected }: { state: SimState; connected: boolean }) {
  const [list, setList] = useState<Recording[] | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [speed, setSpeed] = useState(1);
  const action = useAction();
  const { recordingId, replay } = state;
  const disabled = !connected || action.busy;

  const load = useCallback(() => {
    request<Recording[]>('GET', '/api/recordings').then(
      (recordings) => {
        setList([...recordings].sort((a, b) => b.startedAt.localeCompare(a.startedAt)));
        setLoadError(null);
      },
      (e: unknown) => setLoadError(e instanceof Error ? e.message : String(e)),
    );
  }, []);

  useEffect(() => {
    if (!connected) return undefined;
    load();
    if (recordingId === null) return undefined;
    const timer = setInterval(load, 2000);
    return () => clearInterval(timer);
  }, [connected, recordingId, load]);

  const post = (path: string) =>
    void action.run(() => request('POST', `/api/recordings${path}`)).then(load);

  return (
    <Panel
      title="Grabaciones"
      aside={
        recordingId === null ? (
          <button
            type="button"
            className="btn"
            disabled={disabled || replay !== null}
            onClick={() => post('/start')}
          >
            Empezar a grabar
          </button>
        ) : (
          <button
            type="button"
            className="btn btn-primary"
            disabled={disabled}
            onClick={() => post('/stop')}
          >
            Parar grabación
          </button>
        )
      }
    >
      <div className="stack">
        {action.error && (
          <Notice tone="alarm" onDismiss={action.dismiss}>
            {action.error}
          </Notice>
        )}
        {loadError && <Notice tone="alarm">{loadError}</Notice>}
        {replay && (
          <div className="stack" data-testid="replay">
            <p>
              <Status tone="warn">Reproduciendo a ×{replay.speed.toLocaleString('es-ES')}</Status>{' '}
              <span className="small">
                {formatDuration(replay.positionMs)} de {formatDuration(replay.durationMs)}
              </span>
            </p>
            <progress
              aria-label="Avance de la reproducción"
              max={Math.max(1, replay.durationMs)}
              value={replay.positionMs}
            />
            <button type="button" className="btn" disabled={disabled} onClick={() => post('/replay/stop')}>
              Parar reproducción
            </button>
          </div>
        )}
        {list === null ? (
          !loadError && <p className="muted">Cargando grabaciones…</p>
        ) : list.length === 0 ? (
          <p className="muted">
            Sin grabaciones todavía. Graba lo que ven los clientes, fallos incluidos, y reprodúcelo
            después.
          </p>
        ) : (
          <>
            <label className="row small">
              Velocidad de reproducción
              <select
                className="select speed"
                value={speed}
                onChange={(e) => setSpeed(Number(e.target.value))}
              >
                {SPEEDS.map((s) => (
                  <option key={s} value={s}>
                    ×{s.toLocaleString('es-ES')}
                  </option>
                ))}
              </select>
            </label>
            <ul className="list recordings">
              {list.map((r) => (
                <li key={r.id} className="active-fault">
                  <div>
                    <strong>
                      {new Date(r.startedAt).toLocaleString('es-ES', {
                        dateStyle: 'short',
                        timeStyle: 'medium',
                      })}
                    </strong>
                    <div className="small muted">
                      {formatDuration(r.durationMs)} · {formatNumber(r.sizeBytes / 1024, 0)} kB
                      {r.active && ' · grabando'}
                    </div>
                  </div>
                  <button
                    type="button"
                    className="btn"
                    disabled={disabled || r.active || replay !== null || recordingId !== null}
                    onClick={() => post(`/${encodeURIComponent(r.id)}/replay?speed=${speed}`)}
                  >
                    Reproducir
                  </button>
                </li>
              ))}
            </ul>
          </>
        )}
      </div>
    </Panel>
  );
}
