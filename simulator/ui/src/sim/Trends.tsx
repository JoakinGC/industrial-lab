import { useEffect, useRef, useState, type KeyboardEvent, type PointerEvent } from 'react';
import { formatNumber } from './format';
import { HISTORY_MS, runs, type Point, type Sample, type SeriesKey } from './history';
import { TAGS } from './tags';

const HEIGHT = 112;
const LEFT = 34;
const RIGHT = 8;
const PAD = 6;
const MIN_WINDOW_MS = 60_000;

const CHARTS: { key: SeriesKey; unit: string }[] = [
  { key: 'Tank.Level', unit: '%' },
  { key: 'Inflow', unit: 'm³/h' },
  { key: 'Outflow', unit: 'm³/h' },
];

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

const time = (t: number) => new Date(t).toLocaleTimeString('es-ES');
const num = (v: number | null) => (v === null ? '—' : formatNumber(v, 1));

export function Trends({ history }: { history: readonly Sample[] }) {
  const { ref, width } = useWidth();
  const [cursor, setCursor] = useState<number | null>(null);
  const end = history.at(-1)?.t ?? 0;
  const span = Math.min(HISTORY_MS, Math.max(MIN_WINDOW_MS, end - (history[0]?.t ?? end)));
  const x = (t: number) => LEFT + ((t - (end - span)) / span) * (width - LEFT - RIGHT);

  const flowMax = Math.max(
    120,
    ...history.flatMap((s) =>
      (['Inflow', 'Outflow'] as const).flatMap((k) => [s.series[k].seen ?? 0, s.series[k].actual ?? 0]),
    ),
  );
  const top = (key: SeriesKey) => (key === 'Tank.Level' ? 100 : Math.ceil(flowMax / 60) * 60);

  const found = cursor === null ? -1 : history.findIndex((s) => s.t >= cursor);
  const shown = found >= 0 ? history[found] : history.at(-1);

  const onPointer = (event: PointerEvent<HTMLDivElement>) => {
    const box = event.currentTarget.getBoundingClientRect();
    const at = end - span + ((event.clientX - box.left - LEFT) / (width - LEFT - RIGHT)) * span;
    const nearest = history.reduce<Sample | undefined>(
      (best, s) => (!best || Math.abs(s.t - at) < Math.abs(best.t - at) ? s : best),
      undefined,
    );
    setCursor(nearest?.t ?? null);
  };
  const onKey = (event: KeyboardEvent) => {
    const step = event.key === 'ArrowLeft' ? -1 : event.key === 'ArrowRight' ? 1 : 0;
    if (event.key === 'Escape') setCursor(null);
    if (step === 0) return;
    event.preventDefault();
    const from = found >= 0 ? found : history.length - 1;
    setCursor(history[Math.min(history.length - 1, Math.max(0, from + step))]?.t ?? null);
  };

  return (
    <div className="stack">
      <ul className="legend small" aria-label="Leyenda">
        <li>
          <span className="key key-seen" /> Visto por los clientes
        </li>
        <li>
          <span className="key key-real" /> Real, cuando difiere
        </li>
        <li>
          <span className="key key-diff" /> Diferencia
        </li>
        <li>
          <span className="key key-bad" /> Calidad mala
        </li>
      </ul>
      <p className="small muted">
        {cursor === null ? 'Ahora' : shown ? time(shown.t) : ''} · pasa el puntero o usa las flechas
        para consultar un instante.
      </p>
      <div
        ref={ref}
        className="charts"
        tabIndex={0}
        role="group"
        aria-label="Gráficas de nivel y caudales. Flechas izquierda y derecha para recorrer el tiempo."
        onPointerMove={onPointer}
        onPointerDown={onPointer}
        onPointerLeave={() => setCursor(null)}
        onKeyDown={onKey}
        onBlur={() => setCursor(null)}
        data-testid="trends"
        data-samples={history.length}
      >
        {CHARTS.map((chart) => (
          <Chart
            key={chart.key}
            series={chart.key}
            unit={chart.unit}
            history={history}
            shown={shown?.series[chart.key]}
            cursorX={cursor !== null && shown ? x(shown.t) : null}
            x={x}
            max={top(chart.key)}
            width={width}
          />
        ))}
        <div className="axis-x small muted" style={{ paddingLeft: LEFT }}>
          <span>hace {span >= 120_000 ? `${Math.round(span / 60_000)} min` : `${Math.round(span / 1000)} s`}</span>
          <span>ahora</span>
        </div>
      </div>
      <details>
        <summary>Ver como tabla</summary>
        <div className="table-scroll" tabIndex={0} role="region" aria-label="Tabla de valores recientes">
          <table>
            <caption className="small muted">Últimas 20 muestras: visto / real</caption>
            <thead>
              <tr>
                <th>Hora</th>
                <th>Nivel %</th>
                <th>Entrada</th>
                <th>Salida</th>
              </tr>
            </thead>
            <tbody>
              {history
                .slice(-20)
                .reverse()
                .map((s) => (
                  <tr key={s.t}>
                    <td>{time(s.t)}</td>
                    {CHARTS.map(({ key }) => {
                      const p = s.series[key];
                      return (
                        <td key={key}>
                          {p.bad ? 'mala' : num(p.seen)}
                          {(p.differs || p.bad) && p.actual !== null && ` / ${num(p.actual)}`}
                        </td>
                      );
                    })}
                  </tr>
                ))}
            </tbody>
          </table>
        </div>
      </details>
    </div>
  );
}

function Chart(props: {
  series: SeriesKey;
  unit: string;
  history: readonly Sample[];
  shown: Point | undefined;
  cursorX: number | null;
  x: (t: number) => number;
  max: number;
  width: number;
}) {
  const { series, history, shown, x, max, width } = props;
  const y = (v: number) => PAD + (1 - Math.min(max, Math.max(0, v)) / max) * (HEIGHT - 2 * PAD);
  const off = (s: Sample) => s.series[series].differs || s.series[series].bad;
  const line = (run: Sample[], pick: 'seen' | 'actual') =>
    run.map((s) => `${x(s.t).toFixed(1)},${y(s.series[series][pick] ?? 0).toFixed(1)}`).join(' ');

  const seen = runs(history, (s) => s.series[series].seen !== null);
  const diff = runs(history, (s) => s.series[series].differs);
  const bad = runs(history, (s) => s.series[series].bad);
  const actual = runs(history, (s) => off(s) && s.series[series].actual !== null);
  const label = TAGS[series]?.label ?? series;

  return (
    <figure className="chart">
      <figcaption>
        <strong>{label}</strong> <span className="muted small">{props.unit}</span>
        {shown && (
          <span className="chart-now">
            {shown.bad ? (
              <span className="t-bad">■ mala calidad</span>
            ) : (
              <span>visto {num(shown.seen)}</span>
            )}
            {(shown.bad || shown.differs) && shown.actual !== null && <span className="t-real"> ≠ real {num(shown.actual)}</span>}
          </span>
        )}
      </figcaption>
      <svg width={width} height={HEIGHT} aria-hidden="true">
        <defs>
          <pattern id={`bad-${series}`} width="7" height="7" patternUnits="userSpaceOnUse" patternTransform="rotate(45)">
            <line x1="0" y1="0" x2="0" y2="7" className="hatch-line" />
          </pattern>
        </defs>
        {[0, max / 2, max].map((v) => (
          <g key={v}>
            <path d={`M${LEFT} ${y(v)} H${width - RIGHT}`} className="grid" />
            <text x={LEFT - 6} y={y(v) + 4} textAnchor="end" className="t-mark">
              {v}
            </text>
          </g>
        ))}
        <svg x={LEFT} y="0" width={width - LEFT - RIGHT} height={HEIGHT} viewBox={`${LEFT} 0 ${width - LEFT - RIGHT} ${HEIGHT}`}>
          {bad.map((run) => {
            const from = x(run[0]?.t ?? 0) - 2;
            const to = x(run.at(-1)?.t ?? 0) + 2;
            return (
              <rect key={run[0]?.t} x={from} y={PAD} width={to - from} height={HEIGHT - 2 * PAD} fill={`url(#bad-${series})`} />
            );
          })}
          {diff.map((run) => (
            <polygon
              key={run[0]?.t}
              className="diff-band"
              points={`${line(run, 'seen')} ${line([...run].reverse(), 'actual')}`}
            />
          ))}
          {actual.map((run) =>
            run.length > 1 ? (
              <polyline key={run[0]?.t} className="line-real" points={line(run, 'actual')} />
            ) : (
              <circle key={run[0]?.t} className="dot-real" r="2.5" cx={x(run[0]?.t ?? 0)} cy={y(run[0]?.series[series].actual ?? 0)} />
            ),
          )}
          {seen.map((run) =>
            run.length > 1 ? (
              <polyline key={run[0]?.t} className="line-seen" points={line(run, 'seen')} />
            ) : (
              <circle key={run[0]?.t} className="dot-seen" r="2" cx={x(run[0]?.t ?? 0)} cy={y(run[0]?.series[series].seen ?? 0)} />
            ),
          )}
          {props.cursorX !== null && <path d={`M${props.cursorX} 0 V${HEIGHT}`} className="cursor" />}
        </svg>
      </svg>
    </figure>
  );
}
