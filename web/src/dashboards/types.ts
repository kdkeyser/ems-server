import type { Seconds } from '../wire';

/** The fixed values of a dashboard, as the server knows them (Definition.kt; DefinitionTest compares the two). */
export const measurements = [
  'solar', 'house', 'charger', 'heatpump', 'grid', 'grid_import', 'grid_export',
  'battery', 'battery_charged', 'battery_discharged', 'battery_level',
] as const;
export type Measurement = (typeof measurements)[number];

export const calculations = ['average', 'lowest', 'highest', 'energy'] as const;
export type Calculation = (typeof calculations)[number];

export const steps = ['auto', 'one_minute', 'five_minutes', 'quarter', 'hour', 'day', 'week', 'month'] as const;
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

export type Content =
  | { type: 'over_time'; measurements: Measurement[]; calculation: Calculation; step: Step; style: Style; stacked: boolean }
  | { type: 'heatmap'; measurement: Measurement; calculation: Calculation };
export type OverTime = Extract<Content, { type: 'over_time' }>;

/** Of a fixed period, `to` is included. */
export type Period = { type: 'relative'; range: Range } | { type: 'fixed'; from: string; to: string };

/** Zoomed in: from one moment to another, `to` not included. Can be asked for, but not saved. */
export type Exact = { type: 'exact'; from: Seconds; to: Seconds };
export type QueryPeriod = Period | Exact;

export type Chart = { id: number; title: string; wide: boolean; period: Period | null; content: Content };
export type DashboardBody = { name: string; shared: boolean; period: Period; charts: Chart[] };
export type Dashboard = DashboardBody & { id: number; version: number; owner: string; mine: boolean };
export type Summary = { id: number; name: string; owner: string; mine: boolean; shared: boolean };

/** W, Wh or %. Times are the start of each step. Null: no readings, or no such device. */
export type ChartData = OverTimeData | { type: 'heatmap'; values: (number | null)[][] };
export type OverTimeData = {
  type: 'over_time'; from: Seconds; to: Seconds; step: Exclude<Step, 'auto'>; times: Seconds[];
  /** The steps, by start, that the period cuts off, that aren't over yet, or during which the house's energy isn't known all the time. */
  incomplete: Seconds[];
  values: (number | null)[][];
};
