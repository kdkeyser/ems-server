import { ApiError, requester } from '../api';
import { oneOf } from '../wire';
import { errorCodes, type ChartData, type Content, type Dashboard, type DashboardBody, type DashboardErrorCode, type QueryPeriod, type Summary } from './types';

/** This feature has error codes of its own, so that it can be removed as a whole. */
export type Failure = DashboardErrorCode | 'unreachable' | 'unknown';
const failures = [...errorCodes, 'unreachable'] as const;

export const failureOf = (e: unknown): Failure => (e instanceof ApiError && oneOf(failures, e.code)) || 'unknown';
/** The session ended: a reason to show the login page, not a failure. */
export const signedOut = (e: unknown): boolean => e instanceof ApiError && e.status === 401;

const request = requester<DashboardErrorCode>('/api/dashboards', (code) => oneOf(errorCodes, code) ?? 'unknown');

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
