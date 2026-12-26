import { seconds } from '../wire';
import { texts } from './texts';
import {
  steps, type Calculation, type Chart, type Content, type Exact, type Measurement, type OverTimeData, type Period, type QueryPeriod, type Range, type Step,
} from './types';

/*
 * What goes together in one chart. The server checks the same (Definition.kt); here it decides what the form
 * offers, so that nobody runs into a refusal.
 */

export const MAX_MEASUREMENTS = 8;
export const MAX_CHARTS = 12;
const MAX_STEPS = 2000;

export const measurementsOf = (content: Content): Measurement[] => (content.type === 'heatmap' ? [content.measurement] : content.measurements);

const isNet = (m: Measurement) => m === 'grid' || m === 'battery';

export const allowsCalculation = (content: Content, calculation: Calculation) =>
  calculation !== 'energy' || !measurementsOf(content).includes('battery_level');

export const allowsStacking = (content: Content): boolean =>
  content.type === 'over_time' && content.style !== 'lines' && content.measurements.length > 1 &&
  (content.calculation === 'average' || content.calculation === 'energy') &&
  !content.measurements.some((m) => isNet(m) || m === 'battery_level');

/** The nearest allowed chart, after one choice changed. */
export function settle(content: Content): Content {
  const calculation = allowsCalculation(content, content.calculation) ? content.calculation : 'average';
  if (content.type === 'heatmap') return { ...content, calculation };
  const settled = { ...content, calculation };
  return { ...settled, stacked: settled.stacked && allowsStacking(settled) };
}

/** Adds or removes a measurement. Battery level has another unit, so it and the others replace each other. */
export function toggle(chosen: Measurement[], m: Measurement): Measurement[] {
  if (chosen.includes(m)) return chosen.filter((other) => other !== m);
  if (m === 'battery_level') return [m];
  return [...chosen.filter((other) => other !== 'battery_level'), m];
}

/** Another kind of chart about the same thing. */
export function withKind(content: Content, type: Content['type']): Content {
  if (type === content.type) return content;
  const [first = 'solar'] = measurementsOf(content);
  return settle(type === 'heatmap'
    ? { type, measurement: first, calculation: content.calculation }
    : { type, measurements: [first], calculation: content.calculation, step: 'auto', style: 'lines', stacked: false });
}

const DAYS: Record<Range, number> = {
  today: 1, yesterday: 1, last_24_hours: 1, last_7_days: 7, last_30_days: 30, last_12_months: 366, this_week: 7, this_month: 31, this_year: 366,
};
const PER_DAY: Record<Step, number> = { auto: 0, one_minute: 1440, five_minutes: 288, quarter: 96, hour: 24, day: 1, week: 1 / 7, month: 1 / 28 };

export const isValid = (period: QueryPeriod): boolean =>
  period.type !== 'fixed' || (/^20\d\d-/.test(period.from) && /^20\d\d-/.test(period.to) && period.from <= period.to);

const daysIn = (period: Period) => (period.type === 'relative' ? DAYS[period.range]
  : isValid(period) ? (Date.parse(period.to) - Date.parse(period.from)) / 86_400_000 + 1 : 1);

export const allowedSteps = (period: Period): Step[] => steps.filter((step) => daysIn(period) * PER_DAY[step] <= MAX_STEPS);

/** A dashboard can be shown for a longer period than a chart was made for; its steps may then be too small. */
export function fit(content: Content, period: QueryPeriod): Content {
  if (content.type === 'heatmap') return content;
  // Who zooms in wants more detail than the chart was made for.
  return period.type !== 'exact' && allowedSteps(period).includes(content.step) ? content : { ...content, step: 'auto' };
}

const SHORTEST_ZOOM = 5 * 60;

/** The range that these steps cover, first and last included. */
export function selected(data: OverTimeData, first: number, last: number): Exact {
  const from = seconds(Math.max(data.times[first]!, data.from)); // a week or month can have begun before the period
  const to = data.times[last + 1] ?? data.to;
  return { type: 'exact', from, to: seconds(Math.max(to, from + SHORTEST_ZOOM)) };
}

export const newChart = (charts: Chart[]): Chart => ({
  id: nextId(charts), title: '', wide: false, period: null,
  content: { type: 'over_time', measurements: ['solar', 'house'], calculation: 'average', step: 'auto', style: 'lines', stacked: false },
});

export const nextId = (charts: Chart[]) => Math.max(0, ...charts.map((chart) => chart.id)) + 1;

export function titleOf({ title, content }: Pick<Chart, 'title' | 'content'>): string {
  if (title.trim()) return title;
  const t = texts();
  const names = measurementsOf(content).map((m) => t.measurement[m]).join(', ');
  return content.calculation === 'lowest' || content.calculation === 'highest' ? `${names} — ${t.calculations[content.calculation].toLowerCase()}` : names;
}

export const unitOf = (content: Content): 'kW' | 'kWh' | '%' =>
  measurementsOf(content).includes('battery_level') ? '%' : content.calculation === 'energy' ? 'kWh' : 'kW';
