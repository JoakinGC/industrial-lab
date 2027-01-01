import { Status } from '../design/ui';
import { errorState, type Verdict } from './flow';
import { formatCount, formatDuration, formatMoment } from './format';
import type { Trend } from './history';
import type { GatewayStatus, LinkName, Problem } from './types';

const ERROR_WORDS = {
  current: 'Problema actual',
  resolved: 'Último error, ya resuelto',
  unknown: 'Último error registrado',
} as const;

export function ErrorLine(props: { error: Problem; status: GatewayStatus; change: Trend }) {
  const state = errorState(props.error, props.status, props.change);
  return (
    <div className={`error-line error-${state} small`} data-testid={`error-${state}`}>
      <strong>
        <span aria-hidden="true">{state === 'current' ? '■' : state === 'resolved' ? '✓' : '○'} </span>
        {ERROR_WORDS[state]}
      </strong>{' '}
      · {formatMoment(props.error.timestamp, props.status.timestamp)}
      <div className="error-message" lang="en">
        {props.error.message}
      </div>
    </div>
  );
}

function LinkCard(props: {
  name: LinkName;
  label: string;
  status: GatewayStatus;
  change: Trend;
}) {
  const link = props.status.links[props.name];
  const up = link.status === 'UP';
  const since = link.since
    ? `${up ? 'conectado' : 'caído'} desde hace ${formatDuration(Date.parse(props.status.timestamp) - Date.parse(link.since))}`
    : 'nunca ha conectado';
  return (
    <div className={`flow-link ${up ? 'is-up' : 'is-down'}`} data-testid={`link-${props.name}`}>
      <div className="flow-wire" aria-hidden="true">
        <span className="flow-mark">{up ? '▶' : '✕'}</span>
      </div>
      <p className="small muted">{props.label}</p>
      <Status tone={up ? 'ok' : 'alarm'}>{up ? 'Enlace activo' : 'Enlace caído'}</Status>
      <p className="small">{since}</p>
      <p className="small muted">
        {link.reconnections === 1
          ? '1 reconexión'
          : `${formatCount(link.reconnections)} reconexiones`}
      </p>
    </div>
  );
}

function Node(props: { title: string; detail: string; note?: string }) {
  return (
    <div className="flow-node">
      <h3>{props.title}</h3>
      <code className="small">{props.detail}</code>
      {props.note && <p className="small muted">{props.note}</p>}
    </div>
  );
}

export function FlowDiagram(props: { status: GatewayStatus; change: Trend; verdict: Verdict }) {
  const { status, change, verdict } = props;
  const { OPCUA, MQTT } = status.links;
  const symbol = verdict.tone === 'ok' ? '●' : verdict.tone === 'warn' ? '▲' : '■';
  const errors = [OPCUA.lastError, MQTT.lastError];
  if (status.lastError?.source === 'BUFFER') errors.push(status.lastError);
  return (
    <div className="stack">
      <div className={`verdict verdict-${verdict.tone}`} role="status" data-testid="verdict">
        <p className="verdict-title">
          <span aria-hidden="true">{symbol} </span>
          {verdict.title}
        </p>
        <p>{verdict.detail}</p>
      </div>
      <div className="flow">
        <Node title="Planta" detail={OPCUA.endpoint} note="Servidor OPC UA" />
        <LinkCard name="OPCUA" label="OPC UA · suscripción" status={status} change={change} />
        <Node
          title="Pasarela"
          detail={`lab/${status.site}/…`}
          note={`Arrancada hace ${formatDuration(Date.parse(status.timestamp) - Date.parse(status.startedAt))}`}
        />
        <LinkCard name="MQTT" label="MQTT 5 · publicación" status={status} change={change} />
        <Node title="Broker" detail={MQTT.endpoint} note="Servidor MQTT" />
      </div>
      {errors.map(
        (error) => error && <ErrorLine key={error.source} error={error} status={status} change={change} />,
      )}
    </div>
  );
}
