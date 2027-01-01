import type { GatewayStatus, Link, Tag } from './types';

export const link = (over: Partial<Link> = {}): Link => ({
  status: 'UP',
  endpoint: 'opc.tcp://127.0.0.1:4840',
  since: '2026-01-01T10:00:00Z',
  reconnections: 0,
  lastError: null,
  ...over,
});

export const tag = (over: Partial<Tag> = {}): Tag => ({
  tag: 'PumpStation1.Tank.Level',
  label: 'Nivel del depósito',
  topic: 'lab/demo/PumpStation1/Tank/Level',
  nodeId: 's=PumpStation1.Tank.Level',
  namespaceUri: 'urn:industrial-lab:plant',
  unit: '%',
  samplingIntervalMs: 500,
  value: 51.3,
  quality: 'GOOD',
  sourceTimestamp: '2026-01-01T10:00:01Z',
  error: null,
  ...over,
});

export const status = (
  opcua: Partial<Link> = {},
  mqtt: Partial<Link> = {},
  buffered = 0,
): GatewayStatus => ({
  timestamp: '2026-01-01T10:05:00Z',
  startedAt: '2026-01-01T10:00:00Z',
  site: 'demo',
  links: { OPCUA: link(opcua), MQTT: link(mqtt) },
  messages: { published: 10, buffered, discarded: 0 },
  buffer: { sizeBytes: buffered * 100, maxBytes: 268_435_456 },
  tags: [tag()],
  lastError: null,
});
