import { screen, waitFor, within } from '@testing-library/react';
import { beforeEach, describe, expect, test, vi } from 'vitest';
import { barName, move, periodTitle, startOf, toDay, today } from '../dates';
import { fakeServer } from './fakeServer';
import { language, open } from './helpers';

const at = (iso: string) => vi.spyOn(Date, 'now').mockReturnValue(Date.parse(iso));
beforeEach(() => { at('2026-12-26T12:00:00Z'); });

const totals = async () => within(await screen.findByRole('list', { name: 'Totals' }));
const press = (name: string) => screen.getByRole<HTMLButtonElement>('button', { name });
const asked = (server: ReturnType<typeof fakeServer>) => server.calls.filter((c) => c.includes('/history/')).map((c) => c.replace('GET /api/history/', ''));

describe('dates', () => {
  test('today is the day at home', () => {
    at('2026-12-26T22:59:00Z');
    expect(today()).toBe('2026-12-26');
    at('2026-12-26T23:01:00Z');
    expect(today()).toBe('2026-12-27');
  });

  test('periods start on their first day, and move over months of any length', () => {
    expect(['day', 'week', 'month', 'year'].map((p) => startOf(p as 'day', '2026-12-26'))).toEqual(['2026-12-26', '2026-12-21', '2026-12-01', '2026-01-01']);
    expect(startOf('week', '2026-12-27')).toBe('2026-12-21');
    expect(move('month', '2026-03-31', -1)).toBe('2026-02-01');
    expect(move('week', '2027-01-01', -1)).toBe('2026-12-21');
    expect(move('day', '2026-12-31', 1)).toBe('2027-01-01');
    expect(move('year', '2028-02-29', -1)).toBe('2027-01-01');
  });

  test('only real days are accepted from the address', () => {
    expect(['2026-12-26', '2026-02-30', '2026-13-01', 'x', '1999-01-01', null].map(toDay)).toEqual(['2026-12-26', undefined, undefined, undefined, undefined, undefined]);
  });

  test('are named in the language of the browser', () => {
    language('nl-BE');
    expect(periodTitle('month', '2026-12-26')).toBe('december 2026');
    expect(barName('year', '2026-03-01', true)).toBe('maart');
  });
});

describe('history', () => {
  test('a normal user opens today from the menu bar', async () => {
    const server = fakeServer('Anna');
    const user = open('/');
    await user.click(await screen.findByRole('link', { name: 'History' }));
    expect((await totals()).getByRole('listitem', { name: 'Solar' }).textContent).toContain('5.0 kWh');
    // 5 from the roof and 9 from the grid, minus 1 exported and 2 into the battery, plus 1 out of it.
    expect((await totals()).getByRole('listitem', { name: 'House' }).textContent).toContain('12.0 kWh');
    expect(asked(server)).toEqual(['energy?period=day&date=2026-12-26', 'power?date=2026-12-26']);
    expect(screen.getByRole('heading', { name: 'Power (kW)' })).toBeTruthy();
    expect(screen.getByRole('heading', { name: 'Battery level (%)' })).toBeTruthy();
    expect(press('Later').disabled).toBe(true);
  });

  test('steps through weeks, months and years', async () => {
    const server = fakeServer('Anna');
    const user = open('/energy');
    await totals();
    for (const name of ['Week', 'Earlier', 'Month', 'Earlier', 'Year', 'Earlier']) await user.click(press(name));
    await waitFor(() => expect(asked(server).slice(2)).toEqual([
      'energy?period=week&date=2026-12-21', 'energy?period=week&date=2026-12-14',
      'energy?period=month&date=2026-12-01', 'energy?period=month&date=2026-11-01',
      'energy?period=year&date=2026-01-01', 'energy?period=year&date=2025-01-01',
    ]));
    await user.click(press('Later'));
    expect(press('Later').disabled).toBe(true);
    expect(screen.getByRole('heading', { name: '2026' })).toBeTruthy();
  });

  test('gives the numbers of the charts in a table too', async () => {
    fakeServer('Anna');
    open('/energy?period=week&date=2026-12-23');
    await totals();
    const rows = within(screen.getByRole('table', { hidden: true })).getAllByRole('row', { hidden: true }).map((r) => [...r.children].map((c) => c.textContent));
    expect(rows[0]).toEqual(['', 'Solar', 'Rest of the house', 'Charger', 'Heat pump', 'Grid import', 'Grid export', 'Battery charged', 'Battery discharged']);
    expect(rows[1]!.slice(1)).toEqual(['5.0 kWh', '5.0 kWh', '4.0 kWh', '3.0 kWh', '9.0 kWh', '1.0 kWh', '2.0 kWh', '1.0 kWh']);
    expect(rows[2]!.slice(1)).toEqual(Array(8).fill('—'));
  });

  test('says so when the house is not known for all of a day, in the totals, the chart and the table', async () => {
    const server = fakeServer('Anna');
    server.history.bars[1] = { ...server.history.bars[0]!, date: '2026-12-22', houseWh: 9000, houseMissingMinutes: 180 };
    open('/energy?period=week&date=2026-12-23');
    expect((await totals()).getByRole('listitem', { name: 'House' }).textContent).toContain('at least 21.0 kWh');
    expect((await totals()).getByRole('listitem', { name: 'Solar' }).textContent).toContain('10.0 kWh');
    expect(screen.getByText(/A lighter bar is not complete/)).toBeTruthy();
    const rows = within(screen.getByRole('table', { hidden: true })).getAllByRole('row', { hidden: true }).map((r) => [...r.children].map((c) => c.textContent));
    expect([rows[1]![2], rows[2]![2], rows[2]![3]]).toEqual(['5.0 kWh', 'at least 2.0 kWh', '4.0 kWh']);
  });

  test('says nothing of the kind when the house is known all the time', async () => {
    fakeServer('Anna');
    open('/energy?period=week&date=2026-12-23');
    expect((await totals()).getByRole('listitem', { name: 'House' }).textContent).not.toContain('at least');
    expect(screen.queryByText(/lighter bar/)).toBeNull();
  });

  test('leaves out devices without readings', async () => {
    const server = fakeServer('Anna');
    server.history.bars = server.history.bars.map((bar) => ({ ...bar, batteryChargedWh: null, batteryDischargedWh: null, chargerWh: null }));
    open('/energy?period=week');
    expect((await totals()).queryByRole('listitem', { name: 'Charger' })).toBeNull();
    expect(screen.queryByRole('heading', { name: /Battery/ })).toBeNull();
    expect(screen.getByRole('heading', { name: 'Usage (kWh)' })).toBeTruthy();
  });

  test('says when there is nothing to show', async () => {
    const server = fakeServer('Anna');
    server.history.bars = server.history.bars.slice(1);
    open('/energy?period=week');
    expect(await screen.findByText('There are no readings for this period.')).toBeTruthy();
  });

  test('explains a failure and tries again', async () => {
    const server = fakeServer('Anna');
    server.refuse = { call: 'GET /api/history/energy?period=week&date=2026-12-21', status: 502, code: 'history_unavailable' };
    const user = open('/energy?period=week');
    expect(await screen.findByText('The history database does not answer.')).toBeTruthy();
    server.refuse = undefined;
    await user.click(press('Try again'));
    expect((await totals()).getByRole('listitem', { name: 'Solar' })).toBeTruthy();
    expect(screen.queryByText('The history database does not answer.')).toBeNull();
  });

  test('a date in the future or a nonsense period shows today', async () => {
    const server = fakeServer('Anna');
    open('/energy?period=decade&date=2027-05-01');
    await totals();
    expect(asked(server)[0]).toBe('energy?period=day&date=2026-12-26');
  });
});
