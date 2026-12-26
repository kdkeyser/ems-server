/** The fixed values of a dashboard, as the server knows them (Definition.kt; DefinitionTest compares the two). */
export const measurements = [
  'solar', 'house', 'charger', 'heatpump', 'grid', 'grid_import', 'grid_export',
  'battery', 'battery_charged', 'battery_discharged', 'battery_level',
] as const;
export type Measurement = (typeof measurements)[number];

export const calculations = ['average', 'lowest', 'highest', 'energy'] as const;
export type Calculation = (typeof calculations)[number];

export const steps = ['auto', 'five_minutes', 'quarter', 'hour', 'day', 'week', 'month'] as const;
export type Step = (typeof steps)[number];

export const styles = ['lines', 'area', 'bars'] as const;
export type Style = (typeof styles)[number];

export const ranges = [
  'today', 'yesterday', 'last_24_hours', 'last_7_days', 'last_30_days', 'last_12_months', 'this_week', 'this_month', 'this_year',
] as const;
export type Range = (typeof ranges)[number];

export const errorCodes = [
  'invalid_input', 'name_required', 'text_too_long', 'no_measurements', 'too_many_measurements', 'duplicate_measurement',
  'mixed_units', 'level_has_no_energy', 'cannot_stack', 'bad_period', 'too_many_steps', 'too_many_charts',
  'too_many_dashboards', 'dashboard_not_found', 'not_yours', 'dashboard_changed', 'unreadable', 'history_off', 'history_unavailable',
] as const;
export type DashboardErrorCode = (typeof errorCodes)[number];
