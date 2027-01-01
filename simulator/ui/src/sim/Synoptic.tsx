import { useSyncExternalStore } from 'react';
import { formatNumber } from './format';
import { readTag, type Reading } from './reading';
import { findTag, tagId } from './tags';
import type { SimState } from './types';

/**
 * Two drawings of the same station: a wide one and a tall one, so that on a phone the text is not
 * shrunk to nothing.
 */
const NARROW = '(max-width: 640px)';

function useNarrow(): boolean {
  return useSyncExternalStore(
    (notify) => {
      const query = window.matchMedia(NARROW);
      query.addEventListener('change', notify);
      return () => query.removeEventListener('change', notify);
    },
    () => window.matchMedia(NARROW).matches,
  );
}

type XY = [number, number];

interface Layout {
  width: number;
  height: number;
  tank: { x: number; y: number; w: number; h: number };
  pipes: string[];
  arrows: string[];
  pumps: [XY, XY];
  inflow: XY;
  outflow: XY;
  pressure: XY;
  temperature: XY;
}

const WIDE: Layout = {
  width: 800,
  height: 380,
  tank: { x: 232, y: 40, w: 150, h: 270 },
  pipes: [
    'M0 56 H262 V66',
    'M382 290 H440 V110 H494',
    'M440 270 H494',
    'M546 110 H620 V270 H546',
    'M620 190 H800',
  ],
  arrows: ['M70 49 l12 7 -12 7z', 'M760 183 l12 7 -12 7z'],
  pumps: [
    [520, 110],
    [520, 270],
  ],
  inflow: [4, 70],
  outflow: [640, 94],
  pressure: [640, 204],
  temperature: [232, 318],
};

const TALL: Layout = {
  width: 360,
  height: 608,
  tank: { x: 108, y: 96, w: 150, h: 190 },
  pipes: [
    'M150 46 H183 V96',
    'M183 286 V318 M90 318 H270 M90 318 V339 M270 318 V339',
    'M116 365 H150 V476 H220 V365 H244',
    'M185 476 V506',
  ],
  arrows: ['M160 39 l12 7 -12 7z', 'M178 490 l7 12 7 -12z'],
  pumps: [
    [90, 365],
    [270, 365],
  ],
  inflow: [4, 0],
  outflow: [14, 508],
  pressure: [196, 508],
  temperature: [206, 6],
};

const LEVEL_MARKS = [
  { level: 85, label: '85 B2 ▲' },
  { level: 70, label: '70 B1 ▲' },
  { level: 50, label: '50 B2 ▼' },
  { level: 30, label: '30 B1 ▼' },
];

export function Synoptic({ state }: { state: SimState }) {
  const narrow = useNarrow();
  const layout = narrow ? TALL : WIDE;
  const read = (path: string): Reading | null => {
    const tag = findTag(state, path);
    return tag ? readTag(tag, path, state.timestamp) : null;
  };
  const level = findTag(state, 'Tank.Level');
  const levelReading = read('Tank.Level');
  const actualLevel = typeof level?.actualValue === 'number' ? level.actualValue : 0;
  const seenLevel = typeof level?.value === 'number' ? level.value : null;
  const bad = seenLevel === null;
  const { tank } = layout;
  const clamp = (v: number) => Math.min(100, Math.max(0, v));
  const levelY = (v: number) => tank.y + tank.h * (1 - clamp(v) / 100);

  const description =
    `Sinóptico. Nivel ${bad ? 'con mala calidad' : `${levelReading?.seen ?? ''} por ciento`}, ` +
    `entrada ${read('Inflow')?.seen ?? ''}, salida ${read('Outflow')?.seen ?? ''} metros cúbicos por hora.`;

  return (
    <svg
      className="synoptic"
      viewBox={`0 0 ${layout.width} ${layout.height}`}
      role="group"
      aria-label={description}
      data-testid="synoptic"
    >
      <defs>
        <pattern id="hatch-bad" width="8" height="8" patternUnits="userSpaceOnUse" patternTransform="rotate(45)">
          <line x1="0" y1="0" x2="0" y2="8" className="hatch-line" />
        </pattern>
      </defs>

      {layout.pipes.map((d) => (
        <path key={d} d={d} className="pipe" />
      ))}
      {layout.arrows.map((d) => (
        <path key={d} d={d} className="arrow" />
      ))}

      <g data-testid="tank">
        <rect x={tank.x} y={tank.y} width={tank.w} height={tank.h} className="tank-back" />
        <rect
          x={tank.x}
          y={tank.y}
          width={tank.w}
          height={tank.h}
          className="liquid"
          fill={bad ? 'url(#hatch-bad)' : undefined}
          style={{ transform: `scaleY(${clamp(seenLevel ?? actualLevel) / 100})` }}
        />
        <rect x={tank.x} y={tank.y} width={tank.w} height={tank.h} className="tank-wall" />
        {LEVEL_MARKS.map((mark) => (
          <g key={mark.level}>
            <path d={`M${tank.x - 8} ${levelY(mark.level)} h16`} className="mark" />
            <text x={tank.x - 12} y={levelY(mark.level) + 4} className="t-mark" textAnchor="end">
              {mark.label}
            </text>
          </g>
        ))}
        {((bad && levelReading?.actualKnown) || levelReading?.differs) && (
          <path d={`M${tank.x} ${levelY(actualLevel)} h${tank.w}`} className="actual-line" />
        )}
        <g transform={`translate(${tank.x + tank.w / 2} ${tank.y + tank.h / 2})`}>
          <text y="-22" textAnchor="middle" className="t-label">
            Nivel
          </text>
          <text y="14" textAnchor="middle" className="t-big" data-testid="level-value">
            {bad ? '—' : levelReading?.seen}
            <tspan className="t-unit"> %</tspan>
          </text>
          {levelReading && (
            <Notes lines={problems(levelReading)} x={0} y={40} bad={bad} anchor="middle" />
          )}
        </g>
      </g>

      {layout.pumps.map(([x, y], i) => (
        <Pump key={i} n={i + 1} x={x} y={y} state={state} read={read} />
      ))}

      <Readout at={layout.inflow} label="Entrada" reading={read('Inflow')} id="inflow" />
      <Readout at={layout.outflow} label="Salida" reading={read('Outflow')} id="outflow" />
      <Readout at={layout.pressure} label="Presión" reading={read('Pressure')} id="pressure" />
      <Readout at={layout.temperature} label="Temperatura" reading={read('Tank.Temperature')} id="temperature" compact />
    </svg>
  );
}

/** Lines saying how a reading is not a healthy one; none if it is. */
function problems(reading: Reading): string[] {
  if (reading.bad) return ['■ Mala calidad', ...(reading.actualKnown ? [`real ${reading.actual}`] : [])];
  return [
    ...(reading.delayMs > 0 ? [`▲ retraso ${formatNumber(reading.delayMs / 1000, 0)} s`] : []),
    ...(reading.differs ? [`≠ real ${reading.actual}`] : []),
  ];
}

function Notes(props: { lines: string[]; x: number; y: number; bad: boolean; anchor?: 'middle' }) {
  return props.lines.map((line, i) => (
    <text
      key={i}
      x={props.x}
      y={props.y + i * 18}
      textAnchor={props.anchor}
      className={props.bad && i === 0 ? 't-bad' : 't-real'}
    >
      {line}
    </text>
  ));
}

function Readout(props: { at: XY; label: string; reading: Reading | null; id: string; compact?: boolean }) {
  const { reading, compact } = props;
  if (!reading) return null;
  const notes = problems(reading);
  const [x, y] = props.at;
  const tone = reading.bad ? 'bad' : notes.length > 0 ? 'warn' : 'ok';
  if (compact) {
    return (
      <g transform={`translate(${x} ${y})`} data-testid={`readout-${props.id}`}>
        <text y="18" className="t-label">
          {props.label} <tspan className="t-value-small">{reading.seen} {reading.unit}</tspan>
        </text>
        <Notes lines={notes} x={0} y={36} bad={reading.bad} />
      </g>
    );
  }
  return (
    <g transform={`translate(${x} ${y})`} data-testid={`readout-${props.id}`}>
      <rect width="150" height="88" className={`readout readout-${tone}`} />
      <text x="8" y="17" className="t-label">
        {props.label}
      </text>
      <text x="8" y="43" className="t-value">
        {reading.seen}
        <tspan className="t-unit"> {reading.unit}</tspan>
      </text>
      <Notes lines={notes} x={8} y={63} bad={reading.bad} />
    </g>
  );
}

function Pump(props: {
  n: number;
  x: number;
  y: number;
  state: SimState;
  read: (path: string) => Reading | null;
}) {
  const { n, x, y, state } = props;
  const running = findTag(state, `Pump${n}.Running`);
  const current = props.read(`Pump${n}.Current`);
  if (!running || !current) return null;
  const tripped = state.faults.some((f) => f.type === 'PUMP_TRIP' && f.target === tagId(`Pump${n}`));
  const bad = running.quality === 'BAD';
  const shown = (bad ? running.actualValue : running.value) === true;
  const actual =
    running.actualValue === null ? 'sin dato' : running.actualValue === true ? 'en marcha' : 'parada';
  const differs = !bad && running.value !== running.actualValue;
  const text = tripped ? '■ Disparada' : bad ? '■ Mala calidad' : shown ? 'En marcha' : 'Parada';
  const notes = bad
    ? [`real: ${actual}`]
    : differs
      ? [`≠ real: ${actual}`]
      : problems(current).map((line, i) => (current.bad && i === 0 ? '■ A sin calidad' : line));

  return (
    <g transform={`translate(${x} ${y})`} data-testid={`pump-${n}`}>
      <circle r="26" className={`pump ${shown ? 'pump-on' : ''} ${tripped || bad ? 'pump-fault' : ''}`} />
      <g className={shown ? 'impeller spinning' : 'impeller'}>
        <path d="M-10 -14 L17 0 L-10 14 Z" />
      </g>
      <text y="46" textAnchor="middle" className="t-label">
        Bomba {n}
      </text>
      <text y="64" textAnchor="middle" className={tripped || bad ? 't-bad' : 't-state'}>
        {text}
      </text>
      <text y="81" textAnchor="middle" className="t-label">
        {current.seen} {current.unit}
      </text>
      <Notes lines={notes} x={0} y={98} bad={false} anchor="middle" />
    </g>
  );
}
