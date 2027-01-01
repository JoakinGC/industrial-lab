import { tagId, TAGS, targetLabel, PLANT } from './tags';
import type { Fault, FaultType } from './types';

export interface ParamSpec {
  name: string;
  label: string;
  min: number;
  max: number;
  required?: boolean;
  /** Only meaningful (and accepted by the API) when the target is one tag. */
  singleTagOnly?: boolean;
  initial?: string;
  hint: string;
}

export interface FaultSpec {
  type: FaultType;
  name: string;
  description: string;
  targets: string[];
  params: ParamSpec[];
}

const ALL_TAGS = ['*', ...Object.keys(TAGS).map(tagId)];
const NUMERIC_TAGS = [
  '*',
  ...Object.entries(TAGS)
    .filter(([, info]) => info.numeric)
    .map(([path]) => tagId(path)),
];

export const FAULTS: FaultSpec[] = [
  {
    type: 'SENSOR_FREEZE',
    name: 'Sensor congelado',
    description: 'El sensor repite el último valor mientras la planta sigue cambiando.',
    targets: ALL_TAGS,
    params: [],
  },
  {
    type: 'SENSOR_NOISE',
    name: 'Ruido en el sensor',
    description: 'La señal llega con ruido aleatorio, como con un cableado defectuoso.',
    targets: NUMERIC_TAGS,
    params: [
      {
        name: 'stdDev',
        label: 'Desviación típica',
        min: 0,
        max: 1e6,
        hint: 'En la unidad de la señal. Vacío: la que corresponda a cada señal.',
      },
    ],
  },
  {
    type: 'BAD_QUALITY',
    name: 'Calidad mala',
    description: 'El dato se marca como no válido: OPC UA da estado Bad y Modbus una excepción.',
    targets: ALL_TAGS,
    params: [],
  },
  {
    type: 'DELAY',
    name: 'Retraso de datos',
    description: 'Los valores llegan tarde, con la marca de tiempo de cuando se midieron.',
    targets: ALL_TAGS,
    params: [
      {
        name: 'delayMs',
        label: 'Retraso (ms)',
        min: 1,
        max: 300_000,
        required: true,
        initial: '5000',
        hint: 'De 1 a 300000 milisegundos.',
      },
    ],
  },
  {
    type: 'CONNECTION_DROP',
    name: 'Corte de conexión',
    description: 'Se cierran las conexiones industriales y se rechazan las nuevas.',
    targets: ['*', 'OPCUA', 'MODBUS'],
    params: [],
  },
  {
    type: 'PUMP_TRIP',
    name: 'Disparo de bomba',
    description: 'La bomba no arranca aunque se le ordene. Es el único fallo que altera la planta.',
    targets: [`${PLANT}.Pump1`, `${PLANT}.Pump2`],
    params: [],
  },
  {
    type: 'ALARM_FLOOD',
    name: 'Avalancha de alarmas',
    description: 'El valor salta por encima y por debajo de un umbral muchas veces seguidas.',
    targets: NUMERIC_TAGS,
    params: [
      {
        name: 'periodMs',
        label: 'Periodo (ms)',
        min: 400,
        max: 3_600_000,
        hint: 'Vacío: 1400 ms.',
      },
      {
        name: 'threshold',
        label: 'Umbral',
        min: -1e6,
        max: 1e6,
        singleTagOnly: true,
        hint: 'Vacío: el umbral de alarma de la señal.',
      },
      {
        name: 'amplitude',
        label: 'Amplitud',
        min: 0,
        max: 1e6,
        singleTagOnly: true,
        hint: 'Cuánto se aleja del umbral. Vacío: un 5 % de este.',
      },
    ],
  },
];

export function faultSpec(type: FaultType): FaultSpec {
  const spec = FAULTS.find((f) => f.type === type);
  if (!spec) throw new Error(`Unknown fault type ${type}`);
  return spec;
}

export function visibleParams(spec: FaultSpec, target: string): ParamSpec[] {
  return spec.params.filter((p) => !p.singleTagOnly || target !== '*');
}

export interface FaultFormValues {
  target: string;
  duration: string;
  params: Record<string, string>;
}

export function initialValues(spec: FaultSpec): FaultFormValues {
  return {
    target: spec.targets[0] ?? '*',
    duration: '',
    params: Object.fromEntries(spec.params.map((p) => [p.name, p.initial ?? ''])),
  };
}

export interface FaultRequest {
  type: FaultType;
  target: string;
  durationSeconds?: number;
  parameters?: Record<string, number>;
}

export type FormResult =
  | { ok: true; request: FaultRequest }
  | { ok: false; errors: Record<string, string> };

/** Accepts a decimal comma, as typed in Spanish. */
function parseDecimal(text: string): number | null {
  const clean = text.trim().replace(',', '.');
  return /^-?(\d+(\.\d*)?|\.\d+)$/.test(clean) ? Number(clean) : null;
}

export function buildRequest(type: FaultType, values: FaultFormValues): FormResult {
  const spec = faultSpec(type);
  const errors: Record<string, string> = {};
  const parameters: Record<string, number> = {};
  const request: FaultRequest = { type, target: values.target };

  if (values.duration.trim() !== '') {
    const seconds = parseDecimal(values.duration);
    if (seconds === null || seconds <= 0 || seconds > 86_400) {
      errors.duration = 'Un número mayor que 0 y como mucho 86400.';
    } else {
      request.durationSeconds = seconds;
    }
  }

  for (const param of visibleParams(spec, values.target)) {
    const text = (values.params[param.name] ?? '').trim();
    if (text === '') {
      if (param.required) errors[param.name] = 'Obligatorio.';
      continue;
    }
    const value = parseDecimal(text);
    if (value === null || value < param.min || value > param.max) {
      errors[param.name] = `Un número entre ${param.min} y ${param.max}.`;
    } else {
      parameters[param.name] = value;
    }
  }

  if (Object.keys(errors).length > 0) return { ok: false, errors };
  if (Object.keys(parameters).length > 0) request.parameters = parameters;
  return { ok: true, request };
}

/** One line for the list of active faults. */
export function describeFault(fault: Fault): string {
  const spec = faultSpec(fault.type);
  const params = Object.entries(fault.parameters).map(([name, value]) => {
    const label = spec.params.find((p) => p.name === name)?.label ?? name;
    return `${label.toLowerCase()}: ${value.toLocaleString('es-ES')}`;
  });
  return [targetLabel(fault.target), ...params].join(' · ');
}

/** Milliseconds left as of the server's `timestamp`, or null if the fault does not expire. */
export function remainingMs(fault: Fault, timestamp: string): number | null {
  return fault.expiresAt === null
    ? null
    : Math.max(0, Date.parse(fault.expiresAt) - Date.parse(timestamp));
}
