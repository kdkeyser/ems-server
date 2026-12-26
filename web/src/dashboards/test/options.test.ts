import { readFileSync } from 'node:fs';
import { BarChart, HeatmapChart, LineChart } from 'echarts/charts';
import { GridComponent, LegendScrollComponent, TooltipComponent, VisualMapContinuousComponent } from 'echarts/components';
import { init, setPlatformAPI, use } from 'echarts/core';
import { SVGRenderer } from 'echarts/renderers';
import { describe, expect, test, vi } from 'vitest';
import { language } from '../../test/helpers';
import { chartOption, formatValue, stepNames, weekdayNames } from '../options';
import type { ChartData, Content, OverTime } from '../types';

use([BarChart, HeatmapChart, LineChart, GridComponent, LegendScrollComponent, TooltipComponent, VisualMapContinuousComponent, SVGRenderer]);
setPlatformAPI({ measureText: (text) => ({ width: text.length * 7 }) }); // jsdom has no canvas to measure with

/** What ECharts really draws. */
function draw(content: Content, data: ChartData) {
  const complaints = [vi.spyOn(console, 'warn'), vi.spyOn(console, 'error')];
  const chart = init(null, null, { renderer: 'svg', ssr: true, width: 700, height: 280 });
  chart.setOption(chartOption(content, data, false));
  const svg = chart.renderToSVGString();
  chart.dispose();
  for (const complaint of complaints) expect(complaint).not.toHaveBeenCalled();
  return svg;
}
const labels = (svg: string) => [...svg.matchAll(/<text[^>]*>([^<]*)</g)].map((m) => m[1]);

const midnight = Date.parse('2026-12-20T23:00:00Z') / 1000; // Monday 21 December at home
const hours = (n: number) => Array.from({ length: n }, (_, i) => midnight + 3600 * i);
const content: OverTime = { type: 'over_time', measurements: ['solar', 'grid'], calculation: 'average', step: 'hour', style: 'lines', stacked: false };
const data = (times: number[], ...values: (number | null)[][]): ChartData => ({ type: 'over_time', from: times[0]!, to: times.at(-1)! + 3600, step: 'hour', times, incomplete: [], values });

describe('over time', () => {
  test('is drawn in kW with a legend, and times below it', () => {
    const drawn = labels(draw(content, data(hours(24), hours(24).map((_, i) => i * 100), hours(24).map((_, i) => 500 - i * 100))));
    expect(drawn).toEqual(expect.arrayContaining(['Solar', 'Grid (net)', '00:00', '12:00', '21:00', '2']));
    expect(drawn).not.toContain('2300');
  });

  test('a missing reading is a gap, not zero', () => {
    const series = (chartOption(content, data(hours(3), [1000, null, 3000], [0, 0, 0]), false).series as { data: unknown[]; connectNulls: boolean }[])[0]!;
    expect(series.data).toEqual([1, null, 3]);
    expect(series.connectNulls).toBe(false);
  });

  test('a reading on its own is visible, also between many', () => {
    const times = hours(100);
    const dots = (values: (number | null)[]) => draw({ ...content, measurements: ['solar'] }, data(times, values)).match(/<path[^>]*fill="#f2a600"|<path[^>]*stroke="#f2a600"[^>]*fill="#fff/g)?.length ?? 0;
    expect(dots(times.map(() => 5))).toBe(0);
    expect(dots(times.map((_, i) => (i === 50 ? 5 : null)))).toBe(1);
  });

  test('stacked bars and one measurement draw as well', () => {
    draw({ ...content, measurements: ['solar', 'charger'], style: 'bars', stacked: true }, data(hours(3), [1, 2, 3], [1, null, 3]));
    expect(labels(draw({ ...content, measurements: ['battery_level'], style: 'area' }, data(hours(3), [40, 50, null])))).toEqual(expect.arrayContaining(['0', '100']));
  });

  test('a bar that is only part of a step is lighter, and says so', () => {
    const bars: OverTime = { ...content, measurements: ['solar'], style: 'bars' };
    const cut = { ...data(hours(3), [1000, 2000, 500]), incomplete: [hours(3)[2]!] };
    const option = chartOption(bars, cut, false);
    expect((option.series as { data: unknown[] }[])[0]!.data).toEqual([1, 2, { value: 0.5, itemStyle: { opacity: 0.45 } }]);
    expect((option.xAxis as { data: string[] }).data[2]).toBe('Mon, Dec 21 02:00 (incomplete)');
    draw(bars, cut);
  });

  test('steps are named for the clock at home', () => {
    expect(stepNames('hour', hours(24)).map((s) => s.short).filter(Boolean)).toEqual(['00:00', '03:00', '06:00', '09:00', '12:00', '15:00', '18:00', '21:00']);
    expect(stepNames('hour', hours(24 * 7)).filter((s) => s.short).map((s) => s.short)).toHaveLength(7);
    // Zoomed in, more often than every 3 hours.
    const minutes = (from: number, n: number) => Array.from({ length: n }, (_, i) => midnight + 60 * (from + i));
    expect(stepNames('one_minute', minutes(850, 145)).map((s) => s.short).filter(Boolean)).toEqual(['14:30', '15:00', '15:30', '16:00', '16:30']);
    expect(stepNames('one_minute', minutes(858, 6)).map((s) => s.short)).toEqual(['14:18', '14:19', '14:20', '14:21', '14:22', '14:23']);
    expect(stepNames('hour', [midnight + 3600])[0]!.long).toBe('Mon, Dec 21 01:00');
    expect(stepNames('week', [midnight])[0]!.long).toBe('Week of Dec 21, 2026');
    language('nl-BE');
    expect(stepNames('month', [midnight])[0]).toEqual({ long: 'december 2026', short: 'dec' });
  });
});

describe('heatmap', () => {
  const week = (cell: (day: number, hour: number) => number | null): ChartData =>
    ({ type: 'heatmap', values: Array.from({ length: 7 }, (_, d) => Array.from({ length: 24 }, (_, h) => cell(d, h))) });
  const map = (measurement: 'solar' | 'grid' | 'battery_level'): Content => ({ type: 'heatmap', measurement, calculation: 'average' });
  type Drawn = { visualMap: { min: number; max: number }; series: { data: number[][] }[] };

  test('has the days from Monday and the hours', () => {
    expect(weekdayNames()).toEqual(['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun']);
    expect(labels(draw(map('solar'), week((d, h) => d * h * 10)))).toEqual(expect.arrayContaining(['Mon', 'Sun', '0', '12']));
  });

  test('is centred on zero when both directions occur, and leaves out what is unknown', () => {
    const option = chartOption(map('grid'), week((d, h) => (d === 0 ? h * 100 - 1500 : null)), false) as unknown as Drawn;
    expect(option.visualMap).toMatchObject({ min: -1.5, max: 1.5 });
    expect(option.series[0]!.data).toHaveLength(24);
    expect(chartOption(map('battery_level'), week(() => 50), false).visualMap).toMatchObject({ min: 0, max: 100 });
    draw(map('solar'), week(() => 0));
  });
});

test('values are written with their unit and direction', () => {
  const of = (change: Partial<OverTime>, value: number | null) => formatValue({ ...content, ...change }, value);
  expect([of({}, -1200), of({}, 350), of({ calculation: 'energy' }, 1500), of({ measurements: ['battery_level'] }, 64), of({}, null)])
    .toEqual(['−1.2 kW', '350 W', '1.5 kWh', '64%', '—']);
  expect([42, -42, 0, -2500].map((value) => of({ calculation: 'energy' }, value))).toEqual(['42 Wh', '−42 Wh', '0 Wh', '−2.5 kWh']);
});

test('devices have the colours of the History page', () => {
  const source = (path: string) => readFileSync(path, 'utf8');
  const history = [...source('src/pages/history/series.ts').matchAll(/#[0-9a-f]{6}/g)].map((m) => m[0]);
  expect(history.length).toBe(12);
  for (const color of history) expect(source('src/dashboards/options.ts')).toContain(color);
});
