import type { ReactNode } from 'react';
import { BufferChart } from './BufferChart';
import { formatBytes, formatCount, formatShare } from './format';
import type { Sample } from './history';
import type { GatewayStatus } from './types';

function Figure(props: { label: string; value: string; note: ReactNode; testId: string; bad?: boolean }) {
  return (
    <div className={`figure ${props.bad ? 'figure-bad' : ''}`}>
      <dt className="small muted">{props.label}</dt>
      <dd className="figure-value" data-testid={props.testId}>
        {props.bad && <span aria-hidden="true">■ </span>}
        {props.value}
      </dd>
      <dd className="small muted">{props.note}</dd>
    </div>
  );
}

export function BufferPanel(props: { status: GatewayStatus; history: readonly Sample[] }) {
  const { messages, buffer } = props.status;
  return (
    <div className="stack">
      <dl className="figures">
        <Figure
          label="Pendientes"
          testId="buffered"
          value={formatCount(messages.buffered)}
          note="esperan confirmación del broker"
        />
        <Figure
          label="Ocupación"
          testId="occupancy"
          value={formatShare(buffer.sizeBytes, buffer.maxBytes)}
          note={
            <>
              <meter
                min={0}
                max={buffer.maxBytes}
                value={buffer.sizeBytes}
                aria-label="Ocupación del buffer"
              />
              {formatBytes(buffer.sizeBytes)} de {formatBytes(buffer.maxBytes)}
            </>
          }
        />
        <Figure
          label="Descartados"
          testId="discarded"
          value={formatCount(messages.discarded)}
          bad={messages.discarded > 0}
          note={messages.discarded > 0 ? 'perdidos desde el arranque' : 'ninguno desde el arranque'}
        />
        <Figure
          label="Publicados"
          testId="published"
          value={formatCount(messages.published)}
          note="confirmados desde el arranque"
        />
      </dl>
      <BufferChart history={props.history} />
    </div>
  );
}
