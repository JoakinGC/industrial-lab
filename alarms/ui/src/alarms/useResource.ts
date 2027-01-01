import { useCallback, useEffect, useState } from 'react';
import { request } from '../lib/api';

export interface Resource<T> {
  data: T | null;
  error: string | null;
  loading: boolean;
  reload: () => void;
}

/** A GET of the API, again every `pollMs` if given. Old data stays while the same URL reloads. */
export function useResource<T>(url: string, pollMs?: number): Resource<T> {
  const [result, setResult] = useState<{ url: string; data: T | null; error: string | null }>({
    url: '',
    data: null,
    error: null,
  });
  const [version, setVersion] = useState(0);

  useEffect(() => {
    let current = true;
    let timer: ReturnType<typeof setTimeout> | undefined;
    const load = () => {
      request<T>('GET', url)
        .then(
          (data) => current && setResult({ url, data, error: null }),
          (e: unknown) =>
            current &&
            setResult((r) => ({
              url,
              data: r.url === url ? r.data : null,
              error: e instanceof Error ? e.message : String(e),
            })),
        )
        .finally(() => {
          if (current && pollMs) timer = setTimeout(load, pollMs);
        });
    };
    load();
    return () => {
      current = false;
      clearTimeout(timer);
    };
  }, [url, pollMs, version]);

  const same = result.url === url;
  return {
    data: same ? result.data : null,
    error: same ? result.error : null,
    loading: !same,
    reload: useCallback(() => setVersion((v) => v + 1), []),
  };
}
