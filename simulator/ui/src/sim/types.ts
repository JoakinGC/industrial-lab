/** Shapes of the simulator HTTP API (docs/SPEC.md). */
export type Value = number | boolean | null;

export interface TagState {
  tag: string;
  type: 'Double' | 'Boolean';
  unit: string | null;
  writable: boolean;
  /** What clients of every protocol see; null when the quality is BAD. */
  value: Value;
  quality: 'GOOD' | 'BAD';
  sourceTimestamp: string;
  /** The value without faults. */
  actualValue: Value;
}

export type FaultType =
  | 'SENSOR_FREEZE'
  | 'SENSOR_NOISE'
  | 'BAD_QUALITY'
  | 'DELAY'
  | 'CONNECTION_DROP'
  | 'PUMP_TRIP'
  | 'ALARM_FLOOD';

export interface Fault {
  id: string;
  type: FaultType;
  target: string;
  parameters: Record<string, number>;
  startedAt: string;
  expiresAt: string | null;
}

export interface ReplayStatus {
  id: string;
  speed: number;
  positionMs: number;
  durationMs: number;
}

export interface SimState {
  timestamp: string;
  mode: 'LIVE' | 'REPLAY';
  tags: TagState[];
  faults: Fault[];
  links: Record<'OPCUA' | 'MODBUS', 'UP' | 'DOWN'>;
  recordingId: string | null;
  replay: ReplayStatus | null;
}

export interface Recording {
  id: string;
  startedAt: string;
  durationMs: number;
  sizeBytes: number;
  active: boolean;
}
