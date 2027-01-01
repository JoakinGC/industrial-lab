import { useEffect, useRef, useState, type KeyboardEvent, type PointerEvent } from 'react';
import { formatCount, formatTime } from './format';
import { niceMax, segments, type Sample } from './history';

const HEIGHT = 140;
const LEFT = 48;
const RIGHT = 8;
const PAD = 8;
const MIN_WINDOW_MS = 60_000;

function useWidth() {
  const ref = useRef<HTMLDivElement>(null);
  const [width, setWidth] = useState(600);
  useEffect(() => {
    const element = ref.current;
    if (!element) return undefined;
    const observer = new ResizeObserver(([entry]) => {
      if (entry) setWidth(Math.max(240, Math.floor(entry.contentRect.width)));
    });
    observer.observe(element);
    return () => observer.disconnect();
  }, []);
  return { ref, width };
}

/** Pending messages over the last minutes: it fills during a cut and drains afterwards. */
export function BufferChart({ history }: { history: readonly Sample[] }) {
  const { ref, width } = useWidth();
  const [cursor, setCursor] = useState<number | null>(null);
  const last = history.at(-1);
  const end = last?.at ?? 0;
  const first = history[0]?.at ?? end;
  const span = Math.max(MIN_WINDOW_MS, end - first);
  const x = (at: number) => LEFT + ((at - (end - span)) / span) * (width - LEFT - RIGHT);
  const peak = Math.max(0, ...history.map((s) => s.buffered));
  const max = niceMax(peak);
  const y = (value: number) => PAD + (1 - value / max) * (HEIGHT - 2 * PAD);

  const found = cursor === null ? -1 : history.findIndex((s) => s.at >= cursor);
  const shown = found >= 0 ? history[found] : last;

  const onPointer = (event: PointerEvent) => {
    const box = event.currentTarget.getBoundingClientRect();
    const at = end - span + ((event.clientX - box.left - LEFT) / (width - LEFT - RIGHT)) * span;
    const nearest = history.reduce<Sample | undefined>(
      (best, s) => (!best || Math.abs(s.at - at) < Math.abs(best.at - at) ? s : best),
      undefined,
    );
    setCursor(nearest?.at ?? null);
  };
  const onKey = (event: KeyboardEvent) => {
    const step = event.key === 'ArrowLeft' ? -1 : event.key === 'ArrowRight' ? 1 : 0;
    if (event.key === 'Escape') setCursor(null);
    if (step === 0) return;
    event.preventDefault();
    const from = found >= 0 ? found : history.length - 1;
    setCursor(history[Math.min(history.length - 1, Math.max(0, from + step))]?.at ?? null);
  };

  const readout = shown
    ? `${cursor === null ? 'Ahora' : formatTime(shown.at)}: ${formatCount(shown.buffered)} pendientes, broker ${shown.brokerUp ? 'conectado' : 'caído'}`
    : '';

  return (
    <figure className="chart">
      <figcaption>
        <h3>Mensajes pendientes</h3>
        <span className="chart-now small" data-testid="chart-readout">
          {readout}
        </span>
      </figcaption>
      <ul className="legend small" aria-label="Leyenda">
        <li>
          <span className="key key-line" /> Pendientes
        </li>
        <li>
          <span className="key key-down" /> Broker caído
        </li>
      </ul>
      <div
        ref={ref}
        className="chart-area"
        tabIndex={0}
        role="group"
        aria-label={`Gráfica de mensajes pendientes. Máximo ${formatCount(peak)}. Usa las flechas para recorrerla.`}
        onPointerMove={onPointer}
        onPointerLeave={() => setCursor(null)}
        onKeyDown={onKey}
        onBlur={() => setCursor(null)}
      >
        <svg width={width} height={HEIGHT} aria-hidden="true">
          <defs>
            <pattern id="down" width="8" height="8" patternUnits="userSpaceOnUse" patternTransform="rotate(45)">
              <line x1="0" y1="0" x2="0" y2="8" className="hatch-line" />
            </pattern>
          </defs>
          {[0, max / 2, max].map((v) => (
            <g key={v}>
              <line className="grid" x1={LEFT} x2={width - RIGHT} y1={y(v)} y2={y(v)} />
              <text x={LEFT - 6} y={y(v) + 4} textAnchor="end">
                {formatCount(v)}
              </text>
            </g>
          ))}
          {history.map((s, i) => {
            const next = history[i + 1];
            return s.brokerUp || !next ? null : (
              <rect
                key={s.at}
                x={x(s.at)}
                width={Math.max(1, x(next.at) - x(s.at) + 0.5)}
                y={PAD}
                height={HEIGHT - 2 * PAD}
                fill="url(#down)"
              />
            );
          })}
          {segments(history).map((run) => {
            const points = run.map((s) => `${x(s.at)},${y(s.buffered)}`).join(' L');
            const from = run[0]?.at ?? end;
            const to = run.at(-1)?.at ?? end;
            return (
              <g key={from}>
                <path className="area" d={`M${x(from)},${y(0)} L${points} L${x(to)},${y(0)} Z`} />
                <path className="line" d={`M${points}`} />
              </g>
            );
          })}
          {shown && cursor !== null && (
            <g>
              <line className="cursor" x1={x(shown.at)} x2={x(shown.at)} y1={PAD} y2={HEIGHT - PAD} />
              <circle className="dot" cx={x(shown.at)} cy={y(shown.buffered)} r="4" />
            </g>
          )}
        </svg>
      </div>
      <div className="axis-x small muted">
        <span>hace {Math.round(span / 1000)} s</span>
        <span>ahora</span>
      </div>
      <details>
        <summary>Ver como tabla</summary>
        <div className="table-scroll" tabIndex={0} role="region" aria-label="Muestras del buffer">
          <table>
            <thead>
              <tr>
                <th scope="col">Hora</th>
                <th scope="col">Pendientes</th>
                <th scope="col">Broker</th>
              </tr>
            </thead>
            <tbody>
              {history
                .slice(-60)
                .reverse()
                .map((s) => (
                  <tr key={s.at}>
                    <td>{formatTime(s.at)}</td>
                    <td>{formatCount(s.buffered)}</td>
                    <td>{s.brokerUp ? 'Conectado' : 'Caído'}</td>
                  </tr>
                ))}
            </tbody>
          </table>
        </div>
      </details>
      <p className="small muted">Se recoge desde que se abre esta página, hasta 5 minutos.</p>
    </figure>
  );
}
