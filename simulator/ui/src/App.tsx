import { useCallback, useState } from 'react';
import { Notice, Panel, Status, ThemeSwitch } from './design/ui';
import { useLiveStream, useNow } from './lib/useLiveStream';
import { Controls } from './sim/Controls';
import { FaultPanel } from './sim/FaultPanel';
import { appendSample, type Sample } from './sim/history';
import { Links } from './sim/Links';
import { Recordings } from './sim/Recordings';
import { Synoptic } from './sim/Synoptic';
import { Trends } from './sim/Trends';
import type { SimState } from './sim/types';

export function App() {
  const [history, setHistory] = useState<readonly Sample[]>([]);
  const record = useCallback((s: SimState) => setHistory((h) => appendSample(h, s)), []);
  const { state: link, data, receivedAt } = useLiveStream<SimState>('/api/stream', record);
  const lost = link === 'lost';
  const now = useNow(lost);
  const connected = link === 'live';

  return (
    <>
      <header className="topbar">
        <div>
          <h1>Estación de bombeo PumpStation1</h1>
          <p className="muted small">Simulador industrial con inyección de fallos</p>
        </div>
        <div className="row" data-testid="summary">
          <Status tone={connected ? 'ok' : lost ? 'alarm' : 'neutral'}>
            {connected ? 'Conectado' : lost ? 'Sin conexión' : 'Conectando'}
          </Status>
          {data && (
            <>
              <Status tone={data.mode === 'REPLAY' ? 'warn' : 'neutral'}>
                {data.mode === 'REPLAY' ? 'Reproducción' : 'En vivo'}
              </Status>
              <Status tone={data.faults.length > 0 ? 'warn' : 'neutral'}>
                {data.faults.length === 0
                  ? 'Sin fallos'
                  : data.faults.length === 1
                    ? '1 fallo activo'
                    : `${data.faults.length} fallos activos`}
              </Status>
              {data.recordingId && <Status tone="alarm">Grabando</Status>}
            </>
          )}
        </div>
        <ThemeSwitch />
      </header>

      <main>
        {!data ? (
          <div className="empty">
            {lost ? (
              <Notice tone="alarm">
                <strong>No se puede conectar con el simulador.</strong> Se sigue intentando.
                Comprueba que está arrancado (<code>scripts/run-simulator.sh</code>).
              </Notice>
            ) : (
              <p role="status">Cargando el estado del simulador…</p>
            )}
          </div>
        ) : (
          <>
            {lost && (
              <div className="banner">
                <Notice tone="alarm">
                  <strong>Conexión con el servidor perdida.</strong> Lo que ves son datos antiguos, de
                  hace <span className="nowrap">{Math.max(0, Math.round((now - receivedAt) / 1000))} s</span>.
                  Reconectando; las órdenes están deshabilitadas.
                </Notice>
              </div>
            )}
            <div className="layout">
              <div className={`area-live ${connected ? '' : 'stale'}`} data-testid="live-data">
                <Panel title="Sinóptico" aside={!connected && <Status tone="alarm">Datos antiguos</Status>}>
                  <Synoptic state={data} />
                </Panel>
                <Panel title="Últimos minutos">
                  <Trends history={history} />
                </Panel>
              </div>
              <div className="area-side">
                <FaultPanel state={data} connected={connected} />
                <Controls state={data} connected={connected} />
              </div>
              <div className="area-extra">
                <Recordings state={data} connected={connected} />
                <Panel title="Enlaces industriales">
                  <Links state={data} connected={connected} />
                </Panel>
              </div>
            </div>
          </>
        )}
      </main>
      <footer className="muted small">
        Herramienta de desarrollo y pruebas con datos inventados. No debe controlar una planta real.
      </footer>
    </>
  );
}
