import { describe, expect, test } from 'vitest';
import { language } from '../../test/helpers';
import { allowedSteps, allowsStacking, fit, isValid, selected, settle, titleOf, toggle, withKind } from '../rules';
import { seconds } from '../../wire';
import type { OverTime, OverTimeData } from '../types';

const chart: OverTime = { type: 'over_time', measurements: ['solar', 'charger'], calculation: 'average', step: 'hour', style: 'bars', stacked: true };

describe('what goes together', () => {
  test('battery level and the others replace each other', () => {
    expect(toggle(['solar', 'grid'], 'battery_level')).toEqual(['battery_level']);
    expect(toggle(['battery_level'], 'solar')).toEqual(['solar']);
    expect(toggle(['solar', 'grid'], 'solar')).toEqual(['grid']);
  });

  test('a choice that no longer fits is dropped, the rest stays', () => {
    expect(settle({ ...chart, measurements: ['battery_level'], calculation: 'energy' })).toEqual({ ...chart, measurements: ['battery_level'], calculation: 'average', stacked: false });
    expect(settle(chart)).toEqual(chart);
    for (const change of [{ style: 'lines' }, { calculation: 'highest' }, { measurements: ['solar', 'grid'] }, { measurements: ['solar'] }] as Partial<OverTime>[]) {
      expect(allowsStacking({ ...chart, ...change }), JSON.stringify(change)).toBe(false);
      expect(settle({ ...chart, ...change })).toMatchObject({ ...change, stacked: false });
    }
  });

  test('another kind of chart is about the same thing', () => {
    const map = withKind({ ...chart, measurements: ['charger', 'solar'], calculation: 'energy' }, 'heatmap');
    expect(map).toEqual({ type: 'heatmap', measurement: 'charger', calculation: 'energy' });
    expect(withKind(map, 'over_time')).toMatchObject({ measurements: ['charger'], calculation: 'energy', step: 'auto' });
  });

  test('no steps that are too fine for the period', () => {
    expect(allowedSteps({ type: 'relative', range: 'today' })).toContain('five_minutes');
    expect(allowedSteps({ type: 'relative', range: 'last_30_days' })).toEqual(['auto', 'hour', 'day', 'week', 'month']);
    expect(allowedSteps({ type: 'fixed', from: '2020-01-01', to: '2026-12-31' })).toEqual(['auto', 'week', 'month']);
  });

  test('selecting steps gives the exact range they cover', () => {
    const data: OverTimeData = { type: 'over_time', from: seconds(1000), to: seconds(4600), step: 'five_minutes', times: [900, 1200, 1500, 1800, 2100, 4300].map(seconds), incomplete: [], values: [] };
    expect(selected(data, 1, 3)).toEqual({ type: 'exact', from: 1200, to: 2100 });
    expect(selected(data, 0, 5)).toEqual({ type: 'exact', from: 1000, to: 4600 }); // never beyond what is shown
    expect(selected({ ...data, step: 'one_minute', times: [1200, 1260, 1320].map(seconds) }, 1, 1)).toEqual({ type: 'exact', from: 1260, to: 1560 }); // at least 5 minutes
  });

  test('zoomed in, a chart gets the steps that suit the range', () => {
    expect(fit({ ...chart, step: 'month' }, { type: 'exact', from: seconds(0), to: seconds(3600) })).toEqual({ ...chart, step: 'auto' });
  });

  test('periods while typing a date', () => {
    const period = (from: string, to: string) => isValid({ type: 'fixed', from, to });
    expect([period('2026-01-01', '2026-01-01'), period('2026-01-02', '2026-01-01'), period('', '2026-01-01'), period('0002-01-01', '2026-01-01')]).toEqual([true, false, false, false]);
  });

  test('a chart without a title says what it shows', () => {
    language('nl-BE');
    expect(titleOf({ title: ' ', content: { ...chart, calculation: 'highest' } })).toBe('Zon, Lader — hoogste');
    expect(titleOf({ title: 'Auto', content: chart })).toBe('Auto');
  });
});
