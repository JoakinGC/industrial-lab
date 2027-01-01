import { afterEach, describe, expect, it, vi } from 'vitest';
import { ApiError, problemDetail, request } from './api';

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('request', () => {
  it('raises the detail of a problem+json answer', async () => {
    vi.stubGlobal('fetch', () =>
      Promise.resolve(new Response('{"detail":"Already recording r1"}', { status: 409 })),
    );
    await expect(request('POST', '/x')).rejects.toEqual(new ApiError(409, 'Already recording r1'));
  });

  it('explains an unreachable server', async () => {
    vi.stubGlobal('fetch', () => Promise.reject(new TypeError('failed')));
    await expect(request('GET', '/x')).rejects.toThrow('No se pudo contactar');
  });

  it('accepts an empty answer', async () => {
    vi.stubGlobal('fetch', () => Promise.resolve(new Response(null, { status: 204 })));
    await expect(request('DELETE', '/x')).resolves.toBeUndefined();
  });

  it('has no detail for a proxy error page', () => {
    expect(problemDetail('<h1>Bad gateway</h1>')).toBeUndefined();
  });
});
