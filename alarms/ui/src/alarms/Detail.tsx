import { EVENT, formatMoment, formatValue, NOTICE_STATUS, STATE } from './format';
import { Loading } from './parts';
import type { AlarmDetail } from './types';
import { useResource } from './useResource';

/** What has happened to an alarm and whom it was told to. */
export function Detail(props: { id: number; now: string }) {
  const { data, error, loading } = useResource<AlarmDetail>(`/api/alarms/${props.id}`, 3000);
  if (!data) return <Loading what="el detalle" error={error} loading={loading} />;
  return (
    <div className="detail small">
      <Loading what="el detalle" error={error} loading={false} />
      <div>
        <h4>Sucesos</h4>
        <ol className="list">
          {data.events.map((e, i) => (
            <li key={i}>
              <strong>{EVENT[e.type]}</strong> · {formatMoment(e.at, props.now)}
              {e.by && ` · ${e.by}`}
              {e.value !== null && ` · valor ${formatValue(e.value, data.alarm.unit)}`}
              <span className="muted"> → {STATE[e.state]}</span>
              {e.detail && <div>{e.detail}</div>}
            </li>
          ))}
        </ol>
      </div>
      <div>
        <h4>Avisos</h4>
        {data.notices.length === 0 ? (
          <p className="muted">Ningún aviso propio de esta alarma.</p>
        ) : (
          <ul className="list">
            {data.notices.map((n) => (
              <li key={n.id}>
                <strong>{n.channel}</strong> · {NOTICE_STATUS[n.status]} ·{' '}
                {formatMoment(n.createdAt, props.now)}
                {n.lastError && (
                  <div lang="en" className={n.status === 'FAILED' ? 't-bad' : 'muted'}>
                    {n.lastError}
                  </div>
                )}
              </li>
            ))}
          </ul>
        )}
      </div>
    </div>
  );
}
