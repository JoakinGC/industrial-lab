import { Notice, Panel, Status } from '../design/ui';
import { request } from '../lib/api';
import { findTag, tagId } from './tags';
import type { SimState } from './types';
import { useAction } from './useAction';

export function Controls({ state, connected }: { state: SimState; connected: boolean }) {
  const action = useAction();
  const replay = state.mode === 'REPLAY';
  const disabled = !connected || replay || action.busy;
  const write = (path: string, value: boolean) =>
    void action.run(() => request('POST', `/api/tags/${tagId(path)}`, { value }));
  // The operator needs the truth, not what a faulty sensor tells the clients.
  const isOn = (path: string) => findTag(state, path)?.actualValue === true;
  const auto = isOn('AutoMode');

  return (
    <Panel title="Mando de bombas">
      <div className="stack">
        {replay && (
          <Notice tone="warn">
            Órdenes deshabilitadas: se está reproduciendo una grabación y la planta está en pausa.
            Para la reproducción para volver a operar.
          </Notice>
        )}
        {action.error && (
          <Notice tone="alarm" onDismiss={action.dismiss}>
            {action.error}
          </Notice>
        )}
        <div className="command">
          <strong id="mode-label">Modo</strong>
          <div className="row" role="group" aria-labelledby="mode-label">
            <button
              type="button"
              className="btn"
              aria-pressed={auto}
              disabled={disabled}
              onClick={() => write('AutoMode', true)}
            >
              Automático
            </button>
            <button
              type="button"
              className="btn"
              aria-pressed={!auto}
              disabled={disabled}
              onClick={() => write('AutoMode', false)}
            >
              Manual
            </button>
          </div>
        </div>
        {[1, 2].map((n) => {
          const ordered = isOn(`Pump${n}.Command`);
          return (
            <div className="command" key={n} role="group" aria-label={`Bomba ${n}`}>
              <div>
                <strong>Bomba {n}</strong>{' '}
                <Status tone={ordered ? 'ok' : 'neutral'}>
                  {ordered ? 'Orden: marcha' : 'Orden: paro'}
                </Status>
              </div>
              <div className="row">
                <button
                  type="button"
                  className="btn"
                  disabled={disabled}
                  aria-label={`Arrancar bomba ${n}`}
                  onClick={() => write(`Pump${n}.Command`, true)}
                >
                  Arrancar
                </button>
                <button
                  type="button"
                  className="btn"
                  disabled={disabled}
                  aria-label={`Parar bomba ${n}`}
                  onClick={() => write(`Pump${n}.Command`, false)}
                >
                  Parar
                </button>
              </div>
            </div>
          );
        })}
        <p className="small muted">
          {auto
            ? 'En automático, una orden manual dura hasta que el nivel cruce el siguiente umbral (bomba 1: 70 / 30 %; bomba 2: 85 / 50 %).'
            : 'En manual las bombas solo obedecen tus órdenes.'}
        </p>
      </div>
    </Panel>
  );
}
