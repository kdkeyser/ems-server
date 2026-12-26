import type { ChargerControl } from './live';
import {
  toErrorCode, type CarFailure, type ConfigSource, type ConnectorStatus, type DeviceKind, type ErrorCode, type FieldType,
  type HistoryPeriod, type ManagerMode, type Permission, type Role, type ValidationCode,
} from './wire';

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

export type Values = Record<string, unknown>;
/** How one field of the configuration is shaped; `fields` for an object, `enumValues` for an enum. */
export type FieldSchema = {
  name: string; type: FieldType; required: boolean; nullable: boolean; enumValues?: string[] | null; fields?: FieldSchema[] | null;
};
type ObjectSchema = { fields: FieldSchema[] };
export type ConfigSchema = { grid: ObjectSchema; settings: ObjectSchema; deviceKinds: Record<DeviceKind, ObjectSchema> };
export type ConfigResponse = {
  source: ConfigSource;
  version: number;
  config: { grid: Values; devices: Record<DeviceKind, (Values & { name: string })[]>; ocpp: Values; strategy: string; pollIntervalMs: number };
};
export type FieldProblem = { field: string; code: ValidationCode };

export type CarState =
  | { type: 'off' | 'connecting' | 'connected' | 'retrying' }
  | { type: 'approval_needed'; url: string | null; code: string; expiresAt: number }
  | { type: 'failed'; reason: CarFailure };

/** One day or month, starting on `date`. Null: no readings, or no such device. */
export type EnergyBar = {
  date: string; solarWh: number | null; gridImportWh: number | null; gridExportWh: number | null;
  chargerWh: number | null; heatpumpWh: number | null; batteryChargedWh: number | null; batteryDischargedWh: number | null;
  /** Everything the house used, charger and heat pump included, as on Home. */
  houseWh: number | null;
};
/** Averages over the 5 minutes from `ts` (seconds), with the signs of the EMS: the grid and battery are negative while exporting and discharging. */
export type PowerPoint = {
  ts: number; gridPower: number | null; solarPower: number | null; chargerPower: number | null;
  heatpumpPower: number | null; batteryPower: number | null; batteryCharge: number | null;
};
export type PowerHistory = { from: number; to: number; points: PowerPoint[] };

/** A refusal by the server; the web app has a text for each `code`. `fields` says what is wrong with a configuration. */
export class ApiError extends Error {
  constructor(readonly status: number, readonly code: ErrorCode, readonly fields: FieldProblem[] = []) {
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
    if (Array.isArray(body)) throw new ApiError(response.status, 'invalid_input', body);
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
  energy: (period: HistoryPeriod, date: string) => request<{ bars: EnergyBar[] }>('GET', `/history/energy?period=${period}&date=${date}`),
  power: (date: string) => request<PowerHistory>('GET', `/history/power?date=${date}`),
  config: () => request<ConfigResponse>('GET', '/config'),
  configSchema: () => request<ConfigSchema>('GET', '/config/schema'),
  // Each change names the version it was made on, so that it can't undo what someone else saved since.
  saveGrid: (version: number, grid: Values) => request<ConfigResponse>('PUT', `/config/grid?version=${version}`, grid),
  saveSettings: (version: number, settings: Values) => request<ConfigResponse>('PUT', `/config/settings?version=${version}`, settings),
  addDevice: (version: number, kind: DeviceKind, device: Values) =>
    request<ConfigResponse>('POST', `/config/devices/${kind}?version=${version}`, device),
  replaceDevice: (version: number, kind: DeviceKind, name: string, device: Values) =>
    request<ConfigResponse>('PUT', `/config/devices/${kind}/${encodeURIComponent(name)}?version=${version}`, device),
  removeDevice: (version: number, kind: DeviceKind, name: string) =>
    request<ConfigResponse>('DELETE', `/config/devices/${kind}/${encodeURIComponent(name)}?version=${version}`),
  carState: () => request<CarState>('GET', '/config/car-state'),
  retryCar: () => request<void>('POST', '/config/car-state/retry'),
  users: () => request<User[]>('GET', '/users'),
  addUser: (username: string, password: string, role: Role) => request<User>('POST', '/users', { username, password, role }),
  removeUser: (id: number) => request<void>('DELETE', `/users/${id}`),
  setPassword: (id: number, password: string) => request<void>('PUT', `/users/${id}/password`, { password }),
};
