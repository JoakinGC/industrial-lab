import type { SimState, TagState } from './types';

export const PLANT = 'PumpStation1';

interface TagInfo {
  label: string;
  digits: number;
  numeric: boolean;
}

export const TAGS: Record<string, TagInfo> = {
  'Tank.Level': { label: 'Nivel del depósito', digits: 1, numeric: true },
  'Tank.Temperature': { label: 'Temperatura del depósito', digits: 1, numeric: true },
  Inflow: { label: 'Caudal de entrada', digits: 1, numeric: true },
  Outflow: { label: 'Caudal de salida', digits: 1, numeric: true },
  Pressure: { label: 'Presión de salida', digits: 2, numeric: true },
  'Pump1.Running': { label: 'Bomba 1 en marcha', digits: 0, numeric: false },
  'Pump2.Running': { label: 'Bomba 2 en marcha', digits: 0, numeric: false },
  'Pump1.Command': { label: 'Orden a la bomba 1', digits: 0, numeric: false },
  'Pump2.Command': { label: 'Orden a la bomba 2', digits: 0, numeric: false },
  'Pump1.Current': { label: 'Intensidad de la bomba 1', digits: 1, numeric: true },
  'Pump2.Current': { label: 'Intensidad de la bomba 2', digits: 1, numeric: true },
  AutoMode: { label: 'Modo automático', digits: 0, numeric: false },
};

export const tagId = (path: string) => `${PLANT}.${path}`;

export function findTag(state: SimState, path: string): TagState | undefined {
  const id = tagId(path);
  return state.tags.find((t) => t.tag === id);
}

/** Name of a fault target (tag id, pump id, protocol or *) for people. */
export function targetLabel(target: string): string {
  if (target === '*') return 'Todo';
  if (target === 'OPCUA') return 'OPC UA';
  if (target === 'MODBUS') return 'Modbus TCP';
  const path = target.replace(`${PLANT}.`, '');
  if (path === 'Pump1') return 'Bomba 1';
  if (path === 'Pump2') return 'Bomba 2';
  return TAGS[path]?.label ?? target;
}
