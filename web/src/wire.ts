/**
 * The fixed values the server sends. A new one must be added here before the server's tests pass
 * (WireNamesTest), and then the compiler points out every text and page that must handle it.
 */
export const errorCodes = [
  'invalid_input',
  'not_signed_in', 'invalid_credentials', 'forbidden', 'wrong_origin', 'too_busy',
  'invalid_username', 'password_too_short', 'password_too_long', 'wrong_password',
  'username_taken', 'last_admin', 'cannot_remove_self', 'user_not_found',
  'no_charger', 'current_out_of_range', 'charger_not_found', 'charger_offline', 'charger_timed_out', 'charger_refused',
  'invalid_id_tag', 'reserved_id_tag',
  'device_not_found', 'config_read_only', 'config_changed',
  'history_off', 'history_unavailable',
] as const;
/** `unreachable` and `unknown` are the web app's own. */
export type ErrorCode = (typeof errorCodes)[number] | 'unreachable' | 'unknown';
export const toErrorCode = (code: unknown): ErrorCode => errorCodes.find((known) => known === code) ?? 'unknown';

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

export const permissions = ['MANAGE_USERS', 'MANAGE_SETUP', 'CHANGE_MODE'] as const;
export type Permission = (typeof permissions)[number];

export const managerModes = ['AUTO', 'MANUAL'] as const;
export type ManagerMode = (typeof managerModes)[number];

export const chargerModes = ['SOLAR', 'FIXED'] as const;
export type ChargerMode = (typeof chargerModes)[number];

export const deviceCategories = ['solar', 'grid', 'battery', 'charger', 'heatpump'] as const;
export type DeviceCategory = (typeof deviceCategories)[number];

export const chargerConnections = ['NotConnected', 'Connected', 'Charging', 'Unknown'] as const;
export type ChargerConnection = (typeof chargerConnections)[number];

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
