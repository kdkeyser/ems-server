/**
 * The fixed values the server sends. A new one must be added here before the server's tests pass
 * (WireNamesTest), and then the compiler points out every text and page that must handle it.
 */
/** The `value` as one of the `known` ones, or undefined: for text from the server, an address or a form. */
export const oneOf = <T extends string>(known: readonly T[], value: unknown): T | undefined => known.find((one) => one === value);

/**
 * A moment in seconds since 1970, as the history has them. Everything else (`createdAt`, `startedAt`, `expiresAt`,
 * `updatedAt`) is in milliseconds, as JavaScript's own clock: a plain number. The two can't be mixed up unnoticed.
 */
export type Seconds = number & { readonly unit: 'seconds' };
export const seconds = (value: number) => value as Seconds;
export const toDate = (moment: Seconds) => new Date(moment * 1000);
/** T as it is in JSON, where seconds are plain numbers: for answers that tests make up or load. */
export type Wire<T> = T extends Seconds ? number : T extends object ? { [K in keyof T]: Wire<T[K]> } : T;

export const errorCodes = [
  'invalid_input',
  'not_signed_in', 'invalid_credentials', 'forbidden', 'wrong_origin', 'too_busy',
  'invalid_username', 'password_too_short', 'password_too_long', 'wrong_password',
  'username_taken', 'last_admin', 'cannot_remove_self', 'user_not_found',
  'no_charger', 'current_out_of_range', 'charger_not_found', 'charger_offline', 'charger_timed_out', 'charger_refused',
  'invalid_id_tag', 'reserved_id_tag',
  'device_not_found', 'config_read_only', 'config_changed',
  'history_off', 'history_unavailable', 'logs_off', 'logs_unavailable',
] as const;
/** `unreachable` and `unknown` are the web app's own. */
export type ErrorCode = (typeof errorCodes)[number] | 'unreachable' | 'unknown';
export const toErrorCode = (code: unknown): ErrorCode => oneOf(errorCodes, code) ?? 'unknown';

export const configSources = ['file', 'database'] as const;
export type ConfigSource = (typeof configSources)[number];

/** In the order of the Configuration page. */
export const deviceKinds = ['solar', 'charger', 'battery', 'heatPump', 'car'] as const;
export type DeviceKind = (typeof deviceKinds)[number];

export const fieldTypes = ['string', 'int', 'long', 'double', 'boolean', 'enum', 'object'] as const;
export type FieldType = (typeof fieldTypes)[number];

/** What can be wrong with one field of the configuration. */
export const validationCodes = ['required', 'only_one', 'duplicate_name', 'bad_range'] as const;
export type ValidationCode = (typeof validationCodes)[number];

export const roles = ['admin', 'user'] as const;
export type Role = (typeof roles)[number];

export const permissions = ['MANAGE_USERS', 'MANAGE_SETUP', 'CHANGE_MODE', 'VIEW_LOGS'] as const;
export type Permission = (typeof permissions)[number];

/** From least to most serious. */
export const logLevels = ['DEBUG', 'INFO', 'WARN', 'ERROR'] as const;
export type LogLevel = (typeof logLevels)[number];

export const managerModes = ['AUTO', 'MANUAL'] as const;
export type ManagerMode = (typeof managerModes)[number];

export const chargerModes = ['SOLAR', 'FIXED'] as const;
export type ChargerMode = (typeof chargerModes)[number];

export const deviceCategories = ['solar', 'grid', 'battery', 'charger', 'heatpump'] as const;
export type DeviceCategory = (typeof deviceCategories)[number];

export const chargerConnections = ['NotConnected', 'Connected', 'Charging', 'Unknown'] as const;
export type ChargerConnection = (typeof chargerConnections)[number];
export const chargerChanges = ['starting', 'stopping'] as const;
export type ChargerChange = (typeof chargerChanges)[number];

/** Solar power compared with use. */
export const spareLevels = ['excess', 'balanced', 'short'] as const;
export type SpareLevel = (typeof spareLevels)[number];

/** The `type` of the car connection's state. */
export const carStates = ['off', 'connecting', 'approval_needed', 'connected', 'retrying', 'failed'] as const;
export const carFailures = ['approval_expired', 'login_refused', 'error'] as const;
export type CarFailure = (typeof carFailures)[number];

export const connectorStatuses = [
  'Available', 'Preparing', 'Charging', 'SuspendedEVSE', 'SuspendedEV', 'Finishing', 'Reserved', 'Unavailable', 'Faulted',
] as const;
export type ConnectorStatus = (typeof connectorStatuses)[number];

export const historyPeriods = ['day', 'week', 'month', 'year'] as const;
export type HistoryPeriod = (typeof historyPeriods)[number];
