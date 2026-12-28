import type { ChargerControl } from './live';
import {
  toErrorCode, type CarFailure, type ConfigSource, type ConnectorStatus, type DeviceKind, type ErrorCode, type FieldType,
  type HistoryPeriod, type LogLevel, type ManagerMode, type Permission, type Role, type Seconds, type ValidationCode,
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
  connectors: { connectorId: number; status: ConnectorStatus | null; powerW: number | null }[];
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
  config: { grid: Values; devices: Record<DeviceKind, (Values & { name: string })[]>; ocpp: Values; strategy: string; pollIntervalMs: number; spareFromWatts: number; peakFromWatts: number };
};
/** `at`: microseconds since 1970, different for every line. `part`: the class that logged it. */
export type LogLine = { at: number; level: LogLevel; part: string; message: string; details: string | null };
/** Newest first. `more`: there are older ones. */
export type LogPage = { lines: LogLine[]; more: boolean };
/** Lines of at least `level`, from `from` until just before `until`, both as `LogLine.at`. */
export type LogQuery = { level: LogLevel; from?: number; until?: number; part?: string; search?: string };
const logQuery = (query: LogQuery) => new URLSearchParams(Object.entries(query).flatMap(([name, value]) => (value ? [[name, String(value)]] : []))).toString();
export const logDownload = (query: LogQuery) => `/api/logs/download?${logQuery(query)}`;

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
  /** Minutes with readings during which the house's use isn't known. Above 0, `houseWh` is too little; the rest is of the whole time. */
  houseMissingMinutes: number;
};
export type EnergyHistory = { bars: EnergyBar[] };
/** Averages over the 5 minutes from `ts`, with the signs of the EMS: the grid and battery are negative while exporting and discharging. */
export type PowerPoint = {
  ts: Seconds; gridPower: number | null; solarPower: number | null; chargerPower: number | null;
  heatpumpPower: number | null; batteryPower: number | null; batteryCharge: number | null;
};
export type PowerHistory = { from: Seconds; to: Seconds; points: PowerPoint[] };

/**
 * A refusal by the server; the web app has a text for each `code`. `fields` says what is wrong with a configuration.
 * `unreachable` and `unknown` are the web app's own codes; status 401 means that the session ended.
 */
export class ApiError<Code extends string = ErrorCode> extends Error {
  constructor(readonly status: number, readonly code: Code | 'unreachable' | 'unknown', readonly fields: FieldProblem[] = []) {
    super(code);
  }
}

/** Sends requests to the addresses under `root`, of which `toCode` knows the error codes. Aborting the `signal` gives up. */
export const requester = <Code extends string>(root: string, toCode: (code: unknown) => Code | 'unknown') =>
  async function request<T>(method: string, path: string, body?: unknown, signal?: AbortSignal): Promise<T> {
    let response: Response;
    try {
      response = await fetch(`${root}${path}`, {
        method,
        headers: body === undefined ? undefined : { 'Content-Type': 'application/json' },
        body: body === undefined ? undefined : JSON.stringify(body),
        signal,
      });
    } catch {
      throw new ApiError<Code>(0, 'unreachable');
    }
    if (!response.ok) {
      const refusal = await response.json().catch(() => undefined);
      if (Array.isArray(refusal)) throw new ApiError<Code>(response.status, toCode('invalid_input'), refusal);
      throw new ApiError<Code>(response.status, toCode(refusal?.error));
    }
    return (response.status === 204 ? undefined : await response.json()) as T;
  };

const request = requester('/api', toErrorCode);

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
  energy: (period: HistoryPeriod, date: string) => request<EnergyHistory>('GET', `/history/energy?period=${period}&date=${date}`),
  power: (date: string) => request<PowerHistory>('GET', `/history/power?date=${date}`),
  logs: (query: LogQuery) => request<LogPage>('GET', `/logs?${logQuery(query)}`),
  logParts: () => request<string[]>('GET', '/logs/parts'),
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
