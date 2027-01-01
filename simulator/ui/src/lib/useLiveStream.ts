import { useEffect, useState } from 'react';
import { openLiveStream, type LinkState } from './liveStream';

export interface Live<T> {
  state: LinkState;
  data: T | null;
  /** Client clock when `data` arrived. */
  receivedAt: number;
}

export function useLiveStream<T>(url: string, onData?: (data: T) => void): Live<T> {
  const [state, setState] = useState<LinkState>('connecting');
  const [latest, setLatest] = useState<{ data: T | null; receivedAt: number }>({
    data: null,
    receivedAt: 0,
  });

  useEffect(
    () =>
      openLiveStream<T>({
        url,
        onState: setState,
        onData: (data) => {
          setLatest({ data, receivedAt: Date.now() });
          onData?.(data);
        },
      }),
    [url, onData],
  );

  return { state, ...latest };
}

/** Current time, refreshed every second while `active`. */
export function useNow(active: boolean): number {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    if (!active) return undefined;
    const timer = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(timer);
  }, [active]);
  return now;
}
