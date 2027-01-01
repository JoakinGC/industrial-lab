import { useState } from 'react';
import { Panel, Status } from '../design/ui';
import { toggle } from './filter';
import { formatMoment, NOTICE_STATUS, PRIORITY } from './format';
import { Loading, Pager, PriorityBadge } from './parts';
import type { Channel, ChannelName, Notice, NoticeStatus, Page } from './types';
import { useResource } from './useResource';

const STATUSES: NoticeStatus[] = ['FAILED', 'PENDING', 'HELD', 'GROUPED', 'DELIVERED'];
const CHANNEL: Record<ChannelName, string> = {
  LOG: 'Registro local',
  WEBHOOK: 'Webhook',
  TELEGRAM: 'Telegram',
};
const KIND = { RAISED: 'Alarma', ESCALATED: 'Escalado', SUMMARY: 'Resumen' } as const;

function ChannelCard({ channel, now }: { channel: Channel; now: string }) {
  const error = channel.lastError;
  // The last error stays after it is solved: a later delivery says so.
  const solved =
    error && channel.lastDeliveryAt && Date.parse(channel.lastDeliveryAt) > Date.parse(error.timestamp);
  return (
    <li
      className={`channel ${channel.failed > 0 ? 'channel-failed' : ''}`}
      data-testid={`channel-${channel.name}`}
    >
      <div className="row">
        <h3>{CHANNEL[channel.name]}</h3>
        <Status tone={!channel.enabled ? 'neutral' : channel.failed > 0 ? 'alarm' : 'ok'}>
          {!channel.enabled
            ? 'Desactivado'
            : channel.failed > 0
              ? `${channel.failed} fallidos`
              : 'Activo'}
        </Status>
      </div>
      {!channel.enabled ? (
        <p className="small" lang="en">
          {channel.disabledReason}
        </p>
      ) : (
        <>
          <p className="small muted">
            {channel.target ?? 'sin destino externo'} · desde prioridad {PRIORITY[channel.minPriority]}
          </p>
          <p className="small">
            {channel.waiting} en espera ·{' '}
            {channel.lastDeliveryAt
              ? `última entrega ${formatMoment(channel.lastDeliveryAt, now)}`
              : 'sin entregas desde el arranque'}
          </p>
          {error && (
            <p className={`small ${solved ? 'muted' : 't-bad'}`}>
              {solved ? '✓ Último error, ya superado' : '■ Último error'} ({formatMoment(error.timestamp, now)}):{' '}
              <span lang="en">{error.message}</span>
            </p>
          )}
        </>
      )}
    </li>
  );
}

export function Notices({ channels, now }: { channels: readonly Channel[]; now: string }) {
  const [statuses, setStatuses] = useState<NoticeStatus[]>([]);
  const [channel, setChannel] = useState('');
  const [page, setPage] = useState(0);
  const query = new URLSearchParams({ page: String(page), size: '25' });
  statuses.forEach((s) => query.append('status', s));
  if (channel) query.set('channel', channel);
  const { data, error, loading } = useResource<Page<Notice>>(`/api/notices?${query.toString()}`, 3000);

  return (
    <>
      <Panel title="Canales">
        <ul className="channels">
          {channels.map((c) => (
            <ChannelCard key={c.name} channel={c} now={now} />
          ))}
        </ul>
      </Panel>
      <Panel title="Avisos enviados">
        <div className="stack">
          <div className="filters">
            <fieldset className="choices">
              <legend>Resultado</legend>
              {STATUSES.map((s) => (
                <label key={s}>
                  <input
                    type="checkbox"
                    checked={statuses.includes(s)}
                    onChange={() => {
                      setStatuses((list) => toggle(list, s));
                      setPage(0);
                    }}
                  />
                  {NOTICE_STATUS[s]}
                </label>
              ))}
            </fieldset>
            <label className="field narrow">
              Canal
              <select
                value={channel}
                onChange={(e) => {
                  setChannel(e.target.value);
                  setPage(0);
                }}
              >
                <option value="">Todos</option>
                {channels.map((c) => (
                  <option key={c.name} value={c.name}>
                    {CHANNEL[c.name]}
                  </option>
                ))}
              </select>
            </label>
          </div>
          <Loading what="los avisos" error={error} loading={loading} />
          {data && data.items.length === 0 && <p className="muted">No hay avisos con estos filtros.</p>}
          {data && data.items.length > 0 && (
            <>
              <ul className="list" data-testid="notices">
                {data.items.map((n) => (
                  <li key={n.id} className={`record ${n.status === 'FAILED' ? 'record-failed' : ''}`}>
                    <div className="row">
                      <Status
                        tone={n.status === 'FAILED' ? 'alarm' : n.status === 'DELIVERED' ? 'ok' : 'neutral'}
                      >
                        {NOTICE_STATUS[n.status]}
                      </Status>
                      <strong>{CHANNEL[n.channel]}</strong>
                      <span className="small">
                        {KIND[n.kind]} · {formatMoment(n.createdAt, now)} ·{' '}
                        {n.attempts === 1 ? '1 intento' : `${n.attempts} intentos`}
                        {n.status === 'PENDING' && n.nextAttemptAt
                          ? ` · siguiente ${formatMoment(n.nextAttemptAt, now)}`
                          : ''}
                      </span>
                      <PriorityBadge priority={n.priority} />
                    </div>
                    <p className="small notice-text">{n.text}</p>
                    {n.lastError && (
                      <p className={`small ${n.status === 'FAILED' ? 't-bad' : 'muted'}`} lang="en">
                        {n.lastError}
                      </p>
                    )}
                  </li>
                ))}
              </ul>
              <Pager page={data} onPage={setPage} />
            </>
          )}
        </div>
      </Panel>
    </>
  );
}
