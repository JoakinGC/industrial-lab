/** Shapes of `GET /api/status` (docs/SPEC.md). */
export type LinkName = 'OPCUA' | 'MQTT';

export interface Problem {
  source: 'OPCUA' | 'MQTT' | 'BUFFER';
  message: string;
  timestamp: string;
}

export interface Link {
  status: 'UP' | 'DOWN';
  endpoint: string;
  since: string | null;
  reconnections: number;
  lastError: Problem | null;
}

export type TagValue = number | boolean | string | unknown[] | null;

export interface Tag {
  tag: string;
  label: string | null;
  topic: string;
  nodeId: string;
  namespaceUri: string;
  unit: string | null;
  samplingIntervalMs: number;
  value: TagValue;
  quality: 'GOOD' | 'UNCERTAIN' | 'BAD' | null;
  sourceTimestamp: string | null;
  error: string | null;
}

export interface GatewayStatus {
  timestamp: string;
  startedAt: string;
  site: string;
  links: Record<LinkName, Link>;
  messages: { published: number; buffered: number; discarded: number };
  buffer: { sizeBytes: number; maxBytes: number };
  tags: Tag[];
  lastError: Problem | null;
}
