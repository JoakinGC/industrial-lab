import { useEffect, useReducer, useState } from 'react';
import { Notice, Panel, Status, ThemeSwitch } from './design/ui';
import { useLiveStream, useNow } from './lib/useLiveStream';
import { AlarmList, type Expanded } from './alarms/AlarmList';
import type { Desk } from './alarms/context';
import { draftsReducer, NO_DRAFTS } from './alarms/drafts';
import { formatMoment, since } from './alarms/format';
import { History } from './alarms/History';
import { Notices } from './alarms/Notices';
import { Rules } from './alarms/Rules';
import { Silences } from './alarms/Silences';
import type { Rule, Status as State } from './alarms/types';
import { useResource } from './alarms/useResource';

const VIEWS = [
  ['open', 'Abiertas'],
  ['silences', 'Silencios'],
  ['history', 'Historial'],
  ['rules', 'Reglas'],
  ['notices', 'Avisos'],
] as const;
type View = (typeof VIEWS)[number][0];

function storedName(): string {
  try {
    return localStorage.getItem('operator') ?? '';
  } catch {
    return '';
  }
}

function useOperator() {
  const [operator, setOperator] = useState(storedName);
  useEffect(() => {
    try {
      localStorage.setItem('operator', operator);
    } catch {
      // Private mode: the name just does not survive a reload.
    }
  }, [operator]);
  return [operator, setOperator] as const;
}

export function App() {
  const { state: link, data, receivedAt } = useLiveStream<State>('/api/stream');
  const lost = link === 'lost';
  const now = useNow(lost);
  const connected = link === 'live';
  const [view, setView] = useState<View>('open');
  const [operator, setOperator] = useOperator();
  const [drafts, dispatch] = useReducer(draftsReducer, NO_DRAFTS);
  const [expanded, setExpanded] = useState<Expanded | null>(null);
  // Polled while looking at them, to show their condition; otherwise only to name the silences.
  const rules = useResource<Rule[]>('/api/rules', view === 'rules' ? 2000 : 30_000);
  // While there is no state, asking for it directly can tell why.
  const probe = useResource<unknown>(data ? '/actuator/health' : '/api/status', data ? undefined : 3000);

  const message = (ruleId: string) => rules.data?.find((r) => r.id === ruleId)?.message ?? ruleId;
  const failed = data?.channels.reduce((sum, c) => sum + c.failed, 0) ?? 0;

  const desk: Desk | null = data && {
    operator,
    setOperator,
    drafts,
    dispatch,
    connected,
    now: data.timestamp,
  };

  return (
    <>
      <header className="topbar">
        <div>
          <h1>Alarmas</h1>
          <p className="muted small">Motor de alarmas y avisos</p>
        </div>
        <div className="row" data-testid="summary">
          <Status tone={connected ? 'ok' : lost ? 'alarm' : 'neutral'}>
            {connected ? 'Conectado' : lost ? 'Sin conexión' : 'Conectando'}
          </Status>
          {data && (
            <>
              <Status tone={data.links.OPCUA.status === 'UP' ? 'ok' : 'alarm'}>
                {data.links.OPCUA.status === 'UP' ? 'Planta comunicada' : 'Sin planta'}
              </Status>
              <Status tone={data.counts.ACTIVE_UNACKED > 0 ? 'alarm' : 'neutral'}>
                {data.counts.ACTIVE_UNACKED + data.counts.NORMAL_UNACKED} sin reconocer
              </Status>
              {data.silences.length > 0 && (
                <Status tone="warn">{data.silences.length} en silencio</Status>
              )}
              {failed > 0 && <Status tone="alarm">{failed} avisos fallidos</Status>}
            </>
          )}
        </div>
        <ThemeSwitch />
      </header>
      <p className="safety small" role="note">
        <strong>No es un sistema de seguridad:</strong> no protege personas ni equipos y no debe ser
        la única forma de enterarse de un problema.
      </p>

      <main>
        {!data || !desk ? (
          <div className="empty">
            {lost ? (
              <Notice tone="alarm">
                <strong>No se puede conectar con el motor de alarmas.</strong> Se sigue intentando.
                Comprueba que está arrancado (<code>scripts/run-alarms.sh</code>).
                {probe.error && (
                  <>
                    {' '}
                    <span data-testid="api-error">{probe.error}</span>
                  </>
                )}
              </Notice>
            ) : (
              <p role="status">Cargando las alarmas…</p>
            )}
          </div>
        ) : (
          <>
            {lost && (
              <div className="banner">
                <Notice tone="alarm">
                  <strong>Conexión con el servidor perdida.</strong> Lo que ves son datos antiguos, de
                  hace <span className="nowrap">{Math.max(0, Math.round((now - receivedAt) / 1000))} s</span>.
                  Puede haber alarmas nuevas que no aparecen. Reconectando; las órdenes están
                  deshabilitadas.
                </Notice>
              </div>
            )}
            <div className="warnings">
              {data.databaseError && (
                <Notice tone="alarm">
                  <strong>No se puede escribir en la base de datos.</strong> Las acciones no se
                  guardan. <span lang="en">{data.databaseError.message}</span>
                </Notice>
              )}
              {data.links.OPCUA.status === 'DOWN' && (
                <Notice tone="alarm">
                  <strong>Sin comunicación con la planta.</strong> No se detectan alarmas nuevas y de
                  las abiertas solo se sabe lo último
                  {data.links.OPCUA.since && ` (hace ${since(data.links.OPCUA.since, data.timestamp)})`}.
                </Notice>
              )}
              {data.silences.length > 0 && (
                <div className="silenced" data-testid="silenced">
                  <p>
                    <strong>
                      ⊘ {data.silences.length === 1 ? '1 regla silenciada' : `${data.silences.length} reglas silenciadas`}
                      :
                    </strong>{' '}
                    {data.silences
                      .slice(0, 3)
                      .map((s) => `${message(s.ruleId)} (hasta ${formatMoment(s.expiresAt, data.timestamp)})`)
                      .join(' · ')}
                    {data.silences.length > 3 && ` · y ${data.silences.length - 3} más`}
                  </p>
                  <button type="button" className="btn" onClick={() => setView('silences')}>
                    Ver silencios
                  </button>
                </div>
              )}
            </div>
            <nav className="views row" aria-label="Secciones">
              {VIEWS.map(([id, label]) => (
                <button
                  key={id}
                  type="button"
                  className="btn"
                  aria-current={view === id ? 'page' : undefined}
                  onClick={() => setView(id)}
                >
                  {label}
                  {id === 'open' && ` (${data.alarms.length})`}
                  {id === 'silences' && data.silences.length > 0 && ` (${data.silences.length})`}
                  {id === 'notices' && failed > 0 && ` ■ ${failed}`}
                </button>
              ))}
            </nav>
            <div className={`panels ${connected ? '' : 'stale'}`} data-testid="live-data">
              {!connected && <Status tone="alarm">Datos antiguos</Status>}
              {view === 'open' && (
                <Panel title="Alarmas abiertas">
                  <AlarmList
                    alarms={data.alarms}
                    desk={desk}
                    expanded={expanded}
                    onExpand={setExpanded}
                  />
                </Panel>
              )}
              {view === 'silences' && (
                <Silences desk={desk} active={data.silences} rules={rules.data ?? []} message={message} />
              )}
              {view === 'history' && (
                <History rules={rules.data ?? []} tags={data.tags.map((t) => t.tag)} now={data.timestamp} />
              )}
              {view === 'rules' && <Rules desk={desk} rules={rules} />}
              {view === 'notices' && <Notices channels={data.channels} now={data.timestamp} />}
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
