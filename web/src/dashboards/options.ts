import type { EChartsOption } from 'echarts';
import { clock, HOME_ZONE } from '../dates';
import { formatEnergy, formatWatts } from '../format';
import { language } from '../i18n';
import { colors as deviceColors, type Source } from '../pages/history/series';
import { toDate, type Seconds } from '../wire';
import { unitOf } from './rules';
import { texts } from './texts';
import type { ChartData, Content, Exact, Measurement, OverTime, OverTimeData, Step } from './types';

/** The colours of the History page: one hue per device. Net, in and out of one device differ in lightness. */
const asThere = (source: Source): [light: string, dark: string] => [deviceColors[source].light, deviceColors[source].dark];
const colors: Record<Measurement, [light: string, dark: string]> = {
  solar: asThere('solar'), house: asThere('house'), charger: asThere('charger'), heatpump: asThere('heatpump'),
  grid: ['#1757ac', '#84b9f3'], grid_import: asThere('grid'), grid_export: ['#84b9f3', '#1b64be'],
  battery: ['#007a62', '#5fd9c2'], battery_charged: asThere('battery'), battery_discharged: ['#7ed9c7', '#00705a'], battery_level: asThere('battery'),
};
const inks = {
  light: { text: '#666666', strong: '#191919', grid: '#e7e7e7', axis: '#c2c2c2', surface: '#ffffff', few: '#cce3fd', much: '#0e3d7e', middle: '#efefef', negative: '#ec4647', positive: '#257de0' },
  dark: { text: '#9c9c9c', strong: '#efefef', grid: '#303030', axis: '#474747', surface: '#1e1e1e', few: '#0e3d7e', much: '#cce3fd', middle: '#383838', negative: '#eb6263', positive: '#338ced' },
};

/** With its unit; the values are in W, Wh or %. */
export function formatValue(content: Content, value: number | null | undefined): string {
  if (value === null || value === undefined) return '—';
  const size = Math.abs(value);
  const sign = value < 0 ? '−' : '';
  switch (unitOf(content)) {
    case '%': return `${value}%`;
    case 'kWh': return sign + (size < 1000 ? `${size} Wh` : formatEnergy(size)); // a step of 5 minutes has little energy
    case 'kW': return sign + formatWatts(size);
  }
}

const scale = (content: Content) => (unitOf(content) === '%' ? 1 : 1000);

const day = (moment: Seconds, options: Intl.DateTimeFormatOptions) =>
  new Intl.DateTimeFormat(language(), { timeZone: HOME_ZONE, ...options }).format(toDate(moment));

type StepName = { long: string; short: string };

/** What a step is called: long in the tooltip and table, short under the chart, where only some have room. */
export function stepNames(step: Exclude<Step, 'auto'>, times: Seconds[]): StepName[] {
  const short = { day: 'numeric', month: 'short' } as const;
  switch (step) {
    case 'one_minute':
    case 'five_minutes':
    case 'quarter':
    case 'hour': {
      const span = (times.at(-1)! - times[0]!) / 60;
      const severalDays = span > 2 * 24 * 60;
      const every = [1, 5, 10, 15, 30, 60].find((minutes) => span / minutes <= 9) ?? 180;
      return times.map((time) => {
        const at = clock(toDate(time));
        const long = `${day(time, { weekday: 'short', ...short })} ${at}`;
        if (severalDays) return { long, short: at === '00:00' ? day(time, short) : '' };
        const [hours, minutes] = at.split(':').map(Number);
        return { long, short: (hours! * 60 + minutes!) % every === 0 ? at : '' };
      });
    }
    case 'day': return times.map((time) => ({ long: day(time, { weekday: 'short', ...short, year: 'numeric' }), short: day(time, short) }));
    case 'week': return times.map((time) => ({ long: texts().weekOf(day(time, { ...short, year: 'numeric' })), short: day(time, short) }));
    case 'month': return times.map((time) => ({
      long: day(time, { month: 'long', year: 'numeric' }),
      short: day(time, times.length > 12 ? { month: 'short', year: '2-digit' } : { month: 'short' }),
    }));
  }
}

/** [stepNames], which say of the steps that are not complete that they aren't. */
export const stepNamesOf = ({ step, times, incomplete }: OverTimeData): StepName[] =>
  stepNames(step, times).map((name, i) => (incomplete.includes(times[i]!) ? { ...name, long: texts().incomplete(name.long) } : name));

/** Whether a bar is drawn for a step that isn't complete. */
export const hasLighterBars = (content: Content, data: ChartData): boolean =>
  content.type === 'over_time' && content.style === 'bars' && data.type === 'over_time' &&
  data.times.some((time, i) => data.incomplete.includes(time) && data.values.some((values) => values[i] !== null));

/** The range someone zoomed in to, "Tue, Dec 22, 14:10 – 16:35". */
export const zoomName = ({ from, to }: Exact): string =>
  new Intl.DateTimeFormat(language(), {
    timeZone: HOME_ZONE, weekday: 'short', day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit', hourCycle: 'h23',
  }).formatRange(toDate(from), toDate(to));

/** Monday to Sunday. */
export const weekdayNames = (): string[] =>
  [5, 6, 7, 8, 9, 10, 11].map((d) => new Intl.DateTimeFormat(language(), { timeZone: 'UTC', weekday: 'short' }).format(Date.UTC(2026, 0, d)));

/** Turns the data of a chart into what ECharts draws. */
export function chartOption(content: Content, data: ChartData, dark: boolean): EChartsOption {
  const ink = inks[dark ? 'dark' : 'light'];
  const base = {
    animation: false,
    textStyle: { fontFamily: '"Roboto Variable", sans-serif', color: ink.text },
    grid: { left: 4, right: 16, top: 12, bottom: 4, outerBoundsMode: 'same', outerBoundsContain: 'axisLabel' },
  } satisfies EChartsOption;
  const tooltip = { backgroundColor: ink.surface, borderColor: ink.axis, textStyle: { color: ink.strong, fontSize: 13 }, confine: true };
  if (content.type === 'over_time' && data.type === 'over_time') return { ...base, ...overTime(content, data, dark, base.grid, tooltip) };
  if (content.type === 'heatmap' && data.type === 'heatmap') return { ...base, ...heatmap(content, data, ink, base.grid, tooltip) };
  return base; // the data of the previous choice, for a moment
}

function overTime(content: OverTime, data: OverTimeData, dark: boolean, grid: object, tooltip: object): EChartsOption {
  const ink = inks[dark ? 'dark' : 'light'];
  const names = stepNamesOf(data);
  const labelled = (index: number) => names[index]?.short !== '';
  const bars = content.style === 'bars';
  const several = content.measurements.length > 1;
  return {
    grid: { ...grid, top: several ? 40 : 12 },
    legend: { show: several, type: 'scroll', top: 0, textStyle: { color: ink.strong }, itemHeight: 10, icon: bars ? 'rect' : undefined },
    tooltip: { ...tooltip, trigger: 'axis', valueFormatter: (kilo) => formatValue(content, typeof kilo === 'number' ? Math.round(kilo * scale(content)) : null) },
    xAxis: {
      type: 'category', data: names.map((name) => name.long), boundaryGap: bars,
      axisLabel: { color: ink.text, hideOverlap: true, interval: labelled, formatter: (_: string, index: number) => names[index]?.short ?? '' },
      axisTick: { show: !bars, interval: labelled }, axisLine: { onZero: true, lineStyle: { color: ink.axis } },
    },
    yAxis: {
      type: 'value', ...(unitOf(content) === '%' && { min: 0, max: 100 }),
      axisLabel: { color: ink.text, formatter: (value: number) => value.toLocaleString(language()) }, splitLine: { lineStyle: { color: ink.grid } },
    },
    series: content.measurements.map((m, i) => {
      const values = (data.values[i] ?? []).map((value) => (value === null ? null : value / scale(content)));
      const alone = (at: number) => values[at] !== null && (values[at - 1] ?? null) === null && (values[at + 1] ?? null) === null;
      const dots = values.length <= 62 ? 'all' : values.some((_, at) => alone(at)) ? 'alone' : 'none';
      const common = {
        name: texts().measurement[m], color: colors[m][dark ? 1 : 0], stack: content.stacked ? 'all' : undefined,
        data: values,
      };
      return bars
        ? { ...common, data: values.map((value, at) => (value !== null && data.incomplete.includes(data.times[at]!) ? { value, itemStyle: { opacity: 0.45 } } : value)), type: 'bar' as const, barMaxWidth: 24, itemStyle: content.stacked ? { borderColor: ink.surface, borderWidth: 0.5 } : { borderRadius: 3 } }
        : {
            ...common, type: 'line' as const, lineStyle: { width: 2 }, showSymbol: dots !== 'none', symbolSize: 6, connectNulls: false,
            // No line can be drawn through a reading between two gaps, so it always gets a dot.
            ...(dots === 'alone' && { showAllSymbol: true, symbol: 'none', data: values.map((value, at) => (alone(at) ? { value, symbol: 'circle' } : value)) }),
            ...(content.style === 'area' && { areaStyle: { opacity: content.stacked ? 0.7 : 0.12 } }),
          };
    }),
  };
}

function heatmap(
  content: Extract<Content, { type: 'heatmap' }>, data: Extract<ChartData, { type: 'heatmap' }>, ink: (typeof inks)['light'], grid: object, tooltip: object,
): EChartsOption {
  const days = weekdayNames();
  const kilo = (value: number) => value / scale(content);
  const cells = data.values.flatMap((hours, d) => hours.flatMap((value, h) => (value === null ? [] : [[h, d, kilo(value)]])));
  const values = cells.map((cell) => cell[2]!);
  const most = Math.max(...values.map(Math.abs), 0);
  const net = values.some((value) => value < 0);
  return {
    grid: { ...grid, bottom: 44 },
    tooltip: {
      ...tooltip,
      formatter: (point) => {
        const [h, d, value] = (Array.isArray(point) ? point[0] : point)?.value as [number, number, number];
        return `${days[d]} ${h}:00–${h + 1}:00<br><b>${formatValue(content, Math.round(value * scale(content)))}</b>`;
      },
    },
    xAxis: { type: 'category', data: Array.from({ length: 24 }, (_, h) => `${h}`), axisLabel: { color: ink.text }, axisTick: { show: false }, axisLine: { show: false } },
    yAxis: { type: 'category', data: days, inverse: true, axisLabel: { color: ink.text }, axisTick: { show: false }, axisLine: { show: false } },
    visualMap: {
      // Around zero both directions get a colour of their own; otherwise more is simply stronger.
      min: net ? -most : unitOf(content) === '%' ? 0 : Math.min(0, ...values), max: unitOf(content) === '%' ? 100 : most || 1,
      inRange: { color: net ? [ink.negative, ink.middle, ink.positive] : [ink.few, ink.much] },
      orient: 'horizontal', left: 'center', bottom: 0, itemHeight: 140, itemWidth: 10, calculable: false, textStyle: { color: ink.text },
      text: [formatValue(content, Math.round((unitOf(content) === '%' ? 100 : most) * scale(content))), net ? formatValue(content, Math.round(-most * scale(content))) : `0`],
    },
    series: [{ type: 'heatmap', data: cells, itemStyle: { borderColor: ink.surface, borderWidth: 1 } }],
  };
}
