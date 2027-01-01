/** fetch wrapper that turns problem+json answers into errors carrying their `detail`. */
export class ApiError extends Error {
  readonly status: number;

  constructor(status: number, message: string) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
  }
}

export async function request<T = void>(method: string, path: string, body?: unknown): Promise<T> {
  let response: Response;
  try {
    response = await fetch(path, {
      method,
      signal: AbortSignal.timeout(8000),
      // The simulator wants every POST to declare it, even one without a body.
      ...(body === undefined && method !== 'POST'
        ? {}
        : { headers: { 'Content-Type': 'application/json' } }),
      ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    });
  } catch {
    throw new ApiError(0, 'No se pudo contactar con el servidor.');
  }
  const text = await response.text();
  if (!response.ok) {
    throw new ApiError(response.status, problemDetail(text) ?? `Error HTTP ${response.status}`);
  }
  return (text ? JSON.parse(text) : undefined) as T;
}

export function problemDetail(text: string): string | undefined {
  try {
    const body: unknown = JSON.parse(text);
    if (typeof body === 'object' && body !== null && 'detail' in body) {
      return typeof body.detail === 'string' ? body.detail : undefined;
    }
  } catch {
    // Not JSON (a proxy error page, for instance).
  }
  return undefined;
}
