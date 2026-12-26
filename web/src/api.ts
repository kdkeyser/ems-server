import type { ChargerControl } from './live';
import { toErrorCode, type ConnectorStatus, type ErrorCode, type ManagerMode, type Permission, type Role } from './wire';

export type Me = { id: number; username: string; role: Role; permissions: Permission[] };
export type User = { id: number; username: string; role: Role; createdAt: number };

export type Charger = {
  id: string;
  accepted: boolean;
  vendor: string | null;
  model: string | null;
  online: boolean;
  smartChargingSupported: boolean;
  powerReadable: boolean;
  connectors: { connectorId: number; status: ConnectorStatus; powerW: number | null }[];
};
/** With `acceptsUnknown`, idTags outside the list may charge as well. */
export type IdTags = { idTags: string[]; acceptsUnknown: boolean };
export type ChargingSession = { id: number; chargerId: string; idTag: string | null; startedAt: number; stoppedAt: number | null; energyWh: number | null };

/** A refusal by the server; the web app has a text for each `code`. */
export class ApiError extends Error {
  constructor(readonly status: number, readonly code: ErrorCode) {
    super(code);
  }
}

async function request<T>(method: string, path: string, body?: unknown): Promise<T> {
  let response: Response;
  try {
    response = await fetch(`/api${path}`, {
      method,
      headers: body === undefined ? undefined : { 'Content-Type': 'application/json' },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
  } catch {
    throw new ApiError(0, 'unreachable');
  }
  if (!response.ok) {
    const body = await response.json().catch(() => undefined);
    throw new ApiError(response.status, toErrorCode(body?.error));
  }
  return (response.status === 204 ? undefined : await response.json()) as T;
}

export const api = {
  me: () => request<Me>('GET', '/me'),
  login: (username: string, password: string) => request<Me>('POST', '/login', { username, password }),
  logout: () => request<void>('POST', '/logout'),
  changeOwnPassword: (current: string, password: string) => request<void>('PUT', '/me/password', { current, password }),
  setCharging: (control: ChargerControl) => request<void>('PUT', '/charging', control),
  setMode: (mode: ManagerMode) => request<void>('PUT', '/mode', { mode }),
  chargers: () => request<Charger[]>('GET', '/chargers'),
  setChargerAccepted: (id: string, accepted: boolean) => request<void>('PUT', `/chargers/${encodeURIComponent(id)}/accepted`, { accepted }),
  resetCharger: (id: string) => request<void>('POST', `/chargers/${encodeURIComponent(id)}/reset`),
  clearChargerLimits: (id: string) => request<void>('POST', `/chargers/${encodeURIComponent(id)}/clear-profiles`),
  idTags: () => request<IdTags>('GET', '/idtags'),
  addIdTag: (idTag: string) => request<void>('PUT', `/idtags/${encodeURIComponent(idTag)}`),
  removeIdTag: (idTag: string) => request<void>('DELETE', `/idtags/${encodeURIComponent(idTag)}`),
  sessions: () => request<ChargingSession[]>('GET', '/sessions'),
  users: () => request<User[]>('GET', '/users'),
  addUser: (username: string, password: string, role: Role) => request<User>('POST', '/users', { username, password, role }),
  removeUser: (id: number) => request<void>('DELETE', `/users/${id}`),
  setPassword: (id: number, password: string) => request<void>('PUT', `/users/${id}/password`, { password }),
};
