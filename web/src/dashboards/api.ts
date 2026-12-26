import { errorCodes, type ChartData, type Content, type Dashboard, type DashboardBody, type DashboardErrorCode, type QueryPeriod, type Summary } from './types';

export type Failure = DashboardErrorCode | 'signed_out' | 'unreachable' | 'unknown';

export class DashboardFailure extends Error {
  constructor(readonly code: Failure) {
    super(code);
  }
}

export const failureOf = (e: unknown): Failure => (e instanceof DashboardFailure ? e.code : 'unknown');

/** Not the shared `api`: this feature has its own error codes, so that it can be removed as a whole. */
async function request<T>(method: string, path: string, body?: unknown, signal?: AbortSignal): Promise<T> {
  let response: Response;
  try {
    response = await fetch(`/api/dashboards${path}`, {
      method,
      headers: body === undefined ? undefined : { 'Content-Type': 'application/json' },
      body: body === undefined ? undefined : JSON.stringify(body),
      signal,
    });
  } catch {
    throw new DashboardFailure('unreachable');
  }
  if (response.status === 401) throw new DashboardFailure('signed_out');
  if (!response.ok) {
    const code: unknown = (await response.json().catch(() => undefined))?.error;
    throw new DashboardFailure(errorCodes.find((known) => known === code) ?? 'unknown');
  }
  return (response.status === 204 ? undefined : await response.json()) as T;
}

/** Only what the server stores, whatever else the object carries. */
const bodyOf = ({ name, shared, period, charts }: DashboardBody): DashboardBody => ({ name, shared, period, charts });

export const dashboards = {
  list: () => request<Summary[]>('GET', ''),
  get: (id: number) => request<Dashboard>('GET', `/${id}`),
  add: (body: DashboardBody) => request<Dashboard>('POST', '', bodyOf(body)),
  save: (id: number, version: number, body: DashboardBody) => request<Dashboard>('PUT', `/${id}?version=${version}`, bodyOf(body)),
  remove: (id: number) => request<void>('DELETE', `/${id}`),
  /** Aborting the [signal] makes the server stop too. */
  data: (content: Content, period: QueryPeriod, signal: AbortSignal) => request<ChartData>('POST', '/query', { content, period }, signal),
};
