import { useState } from 'react';
import { request } from '../lib/api';

/** A POST of the API, keeping what it answered when it fails. */
export function useAction() {
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const run = async (path: string, body: unknown): Promise<boolean> => {
    setPending(true);
    setError(null);
    try {
      await request('POST', path, body);
      return true;
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
      return false;
    } finally {
      setPending(false);
    }
  };
  return { pending, error, run, dismiss: () => setError(null) };
}
