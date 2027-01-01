import { useCallback, useEffect, useState } from 'react';
import { Notice, Panel, Status, ThemeSwitch } from './design/ui';
import { request } from './lib/api';
import { useLiveStream, useNow } from './lib/useLiveStream';
import { BufferPanel } from './gateway/BufferPanel';
import { FlowDiagram } from './gateway/FlowDiagram';
import { verdict } from './gateway/flow';
import { formatCount } from './gateway/format';
import { appendSample, toSample, trend, type Sample } from './gateway/history';
import { Tags } from './gateway/Tags';
import type { GatewayStatus } from './gateway/types';

/** The stream cannot say why it fails; asking once for the status can. */
function useApiError(active: boolean): string | null {
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    if (!active) return undefined;
    let current = true;
    const ask = () =>
      request<unknown>('GET', '/api/status').then(
        () => current && setError(null),
        (e: unknown) => current && setError(e instanceof Error ? e.message : String(e)),
      );
    void ask();
    const timer = setInterval(() => void ask(), 3000);
    return () => {
      current = false;
      clearInterval(timer);
    };
  }, [active]);
  return active ? error : null;
}

export function App() {
  const [history, setHistory] = useState<readonly Sample[]>([]);
  const record = useCallback(
    (s: GatewayStatus) => setHistory((h) => appendSample(h, toSample(s))),
    [],
  );
  const { state: link, data, receivedAt } = useLiveStream<GatewayStatus>('/api/stream', record);
  const lost = link === 'lost';
  const now = useNow(lost);
  const connected = link === 'live';
  const apiError = useApiError(lost && !data);
  const change = trend(history);
  const summary = data && verdict(data, change);

  return (
    <>
      <header className="topbar">
        <div>
          <h1>Pasarela OPC UA → MQTT</h1>
          <p className="muted small">{data ? `Sitio ${data.site}` : 'industrial-lab'}</p>
        </div>
        <div className="row" data-testid="summary">
          <Status tone={connected ? 'ok' : lost ? 'alarm' : 'neutral'}>
            {connected ? 'Conectado' : lost ? 'Sin conexión' : 'Conectando'}
          </Status>
          {data && summary && connected && (
            <Status tone={summary.tone}>
              {data.links.MQTT.status === 'DOWN' || data.links.OPCUA.status === 'DOWN'
                ? 'Datos sin llegar'
                : summary.tone === 'ok'
                  ? 'Datos llegando'
                  : 'Revisar datos'}
            </Status>
          )}
          {data && data.messages.discarded > 0 && (
            <Status tone="alarm">{formatCount(data.messages.discarded)} descartados</Status>
          )}
        </div>
        <ThemeSwitch />
      </header>

      <main>
        {!data || !summary ? (
          <div className="empty">
            {lost ? (
              <Notice tone="alarm">
                <strong>No se puede conectar con la pasarela.</strong> Se sigue intentando. Comprueba
                que está arrancada (<code>scripts/run-gateway.sh</code>).
                {apiError && (
                  <>
                    {' '}
                    <span data-testid="api-error">{apiError}</span>
                  </>
                )}
              </Notice>
            ) : (
              <p role="status">Cargando el estado de la pasarela…</p>
            )}
          </div>
        ) : (
          <>
            {lost && (
              <div className="banner">
                <Notice tone="alarm">
                  <strong>Conexión con el servidor perdida.</strong> Lo que ves son datos antiguos, de
                  hace <span className="nowrap">{Math.max(0, Math.round((now - receivedAt) / 1000))} s</span>.
                  Reconectando.
                </Notice>
              </div>
            )}
            {data.messages.discarded > 0 && (
              <div className="alert-discarded">
                <Notice tone="alarm">
                  <strong>
                    Se han perdido {formatCount(data.messages.discarded)} mensajes desde el arranque.
                  </strong>{' '}
                  El buffer se llenó y se borraron los más antiguos, o el broker no los admite. No se
                  pueden recuperar.
                </Notice>
              </div>
            )}
            <div className={`panels ${connected ? '' : 'stale'}`} data-testid="live-data">
              <Panel
                title="Recorrido de los datos"
                aside={!connected && <Status tone="alarm">Datos antiguos</Status>}
              >
                <FlowDiagram status={data} change={change} verdict={summary} />
              </Panel>
              <Panel title="Buffer en disco">
                <BufferPanel status={data} history={history} />
              </Panel>
              <Panel title="Etiquetas">
                <Tags status={data} />
              </Panel>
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
