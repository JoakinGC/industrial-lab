/**
 * Server-sent events with its own reconnection and a silence watchdog.
 *
 * EventSource alone is not enough: it gives up for good on an HTTP error (a proxy answering 502
 * while the server restarts) and does not notice a connection that just went quiet.
 */
export type LinkState = 'connecting' | 'live' | 'lost';

export interface EventSourceLike {
  onmessage: ((event: { data: string }) => void) | null;
  onerror: ((event: unknown) => void) | null;
  close(): void;
}

export interface LiveStreamOptions<T> {
  url: string;
  onData: (data: T) => void;
  onState: (state: LinkState) => void;
  createSource?: (url: string) => EventSourceLike;
  /** Silence after which the data is old and the connection is reopened. */
  staleAfterMs?: number;
  maxRetryMs?: number;
}

export function openLiveStream<T>(options: LiveStreamOptions<T>): () => void {
  const {
    url,
    onData,
    onState,
    createSource = (u: string) => new EventSource(u) as unknown as EventSourceLike,
    staleAfterMs = 3500,
    maxRetryMs = 5000,
  } = options;

  let source: EventSourceLike | null = null;
  let watchdog: ReturnType<typeof setTimeout> | undefined;
  let retry: ReturnType<typeof setTimeout> | undefined;
  let failures = 0;
  let stopped = false;

  const disconnect = () => {
    clearTimeout(watchdog);
    if (source) {
      source.onmessage = null;
      source.onerror = null;
      source.close();
      source = null;
    }
  };

  const fail = () => {
    disconnect();
    onState('lost');
    const wait = Math.min(1000 * 2 ** failures, maxRetryMs);
    failures += 1;
    retry = setTimeout(connect, wait);
  };

  const arm = () => {
    clearTimeout(watchdog);
    watchdog = setTimeout(fail, staleAfterMs);
  };

  function connect() {
    if (stopped) return;
    source = createSource(url);
    source.onerror = fail;
    source.onmessage = (event) => {
      let data: T;
      try {
        data = JSON.parse(event.data) as T;
      } catch {
        return; // Not a state event; the watchdog decides if nothing else arrives.
      }
      failures = 0;
      arm();
      onState('live');
      onData(data);
    };
    arm();
  }

  onState('connecting');
  connect();

  return () => {
    stopped = true;
    clearTimeout(retry);
    disconnect();
  };
}
