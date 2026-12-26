import { act, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest';
import type { LogLine } from '../api';
import { homeClock, homeMoment } from '../dates';
import { fakeServer } from './fakeServer';
import { open } from './helpers';
import { logPage } from './logsWire';

/** A minute after the newest line the fake server has. */
const NOW = logPage.lines[0]!.at / 1000 + 60_000;
const line = (secondsAgo: number, more: Partial<LogLine> = {}): LogLine =>
  ({ at: (NOW - secondsAgo * 1000) * 1000, level: 'INFO', part: 'io.konektis.Main', message: `line ${secondsAgo}`, details: null, ...more });

beforeEach(() => { vi.spyOn(Date, 'now').mockReturnValue(NOW); });
afterEach(() => { vi.useRealTimers(); });

async function logs(prepare: (server: ReturnType<typeof fakeServer>) => void = () => {}, path = '/logs') {
  const server = fakeServer('Koen');
  prepare(server);
  const user = open(path);
  await screen.findByRole('heading', { name: 'Logs' });
  const asked = () => new URLSearchParams(server.calls.filter((call) => call.startsWith('GET /api/logs?')).at(-1)!.split('?')[1]);
  return { server, user, asked };
}
const shown = () => within(screen.getByRole('list', { name: 'Logs' })).getAllByRole('listitem').map((item) => item.textContent);
const choose = async (user: ReturnType<typeof open>, field: string, option: string) => {
  await user.click(screen.getByRole('combobox', { name: field }));
  await user.click(await screen.findByRole('option', { name: option }));
};

describe('the log', () => {
  test('shows the last day, newest first, with the error on request', async () => {
    const { user, asked } = await logs();
    await screen.findByText(/A control cycle failed/);
    expect(shown()[0]).toContain('26/12, 22:31:04ERRORControlLoopA control cycle failed');
    expect(shown()[1]).toContain('INFOMainEMS server starting');
    expect(asked().get('level')).toBe('INFO');
    expect(screen.getByRole('combobox', { name: 'Part' }).textContent).toBe('All');
    expect(Number(asked().get('from'))).toBe((NOW - 24 * 3_600_000) * 1000);
    expect(screen.queryByText(/no answer/)).toBeNull();
    await user.click(screen.getByRole('button', { name: 'Details' }));
    expect(screen.getByText(/java.io.IOException: no answer/)).toBeTruthy();
  });

  test('is filtered by level, period, part and text, all kept in the address', async () => {
    const { user, asked } = await logs();
    await choose(user, 'Level', 'Errors only');
    await waitFor(() => expect(shown()).toHaveLength(1));
    await choose(user, 'Period', 'Last hour');
    await choose(user, 'Part', 'ControlLoop');
    await user.type(screen.getByRole('searchbox', { name: 'Search' }), 'no answer');
    await waitFor(() => expect(asked().get('search')).toBe('no answer'));
    expect(asked().get('part')).toBe('io.konektis.ControlLoop');
    expect(Number(asked().get('from'))).toBe((NOW - 3_600_000) * 1000);
    expect(new URLSearchParams(window.location.search).get('level')).toBe('ERROR');
    const download = screen.getByRole('link', { name: 'Download' }).getAttribute('href')!;
    expect(download).toBe(`/api/logs/download?${asked().toString()}`);
  });

  test('searches once, when the typing stops', async () => {
    const { server, user } = await logs();
    await screen.findByText(/A control cycle failed/);
    const before = server.calls.length;
    await user.type(screen.getByRole('searchbox', { name: 'Search' }), 'abc');
    await waitFor(() => expect(server.calls.length).toBe(before + 1));
  });

  test('an exact period is in the time at home', async () => {
    const { asked } = await logs(undefined, '/logs?period=custom&from=2026-07-01T12:00&to=2026-12-26T23:00');
    await waitFor(() => expect(screen.queryByRole('progressbar')).toBeNull());
    expect(Number(asked().get('from'))).toBe(Date.parse('2026-07-01T10:00Z') * 1000);
    expect(Number(asked().get('until'))).toBe(Date.parse('2026-12-26T22:00Z') * 1000);
    expect(screen.queryByRole('checkbox', { name: 'Follow live' })).toBeNull();
  });

  test('older lines follow on request', async () => {
    const { user } = await logs((s) => { s.logsPerPage = 2; s.logs = [1, 2, 3].map((ago) => line(ago)); });
    await screen.findByText('line 2');
    expect(screen.queryByText('line 3')).toBeNull();
    await user.click(screen.getByRole('button', { name: 'Older' }));
    await screen.findByText('line 3');
    expect(shown()).toHaveLength(3);
    expect(screen.queryByRole('button', { name: 'Older' })).toBeNull();
  });

  test('following adds new lines, also one that was stored late, and each once', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true, toFake: ['setInterval', 'clearInterval'] });
    const { server, user } = await logs((s) => { s.logs = [line(10)]; });
    await screen.findByText('line 10');
    server.logs = [line(8), line(10), line(12)];
    await act(() => vi.advanceTimersByTimeAsync(6_000));
    expect(shown()).toHaveLength(1);
    await user.click(screen.getByRole('checkbox', { name: 'Follow live' }));
    await act(() => vi.advanceTimersByTimeAsync(5_100));
    await screen.findByText('line 8');
    expect(shown().map((text) => /line \d+/.exec(text!)![0])).toEqual(['line 8', 'line 10', 'line 12']);
  });

  test('says why there is nothing to see', async () => {
    const { server, user } = await logs((s) => { s.logs = []; });
    expect(await screen.findByText('Nothing was logged with these choices.')).toBeTruthy();
    server.offline = true;
    await choose(user, 'Level', 'Everything');
    expect(await screen.findByRole('button', { name: 'Try again' })).toBeTruthy();
    server.offline = false;
    server.logs = [line(1)];
    await user.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByText('line 1')).toBeTruthy();
  });
});

test('the time at home is right around a clock change', () => {
  for (const text of ['2026-03-29T01:59', '2026-03-29T03:00', '2026-10-25T01:59', '2026-10-25T03:00', '2026-07-01T00:00'])
    expect(homeClock(homeMoment(text)!)).toBe(text);
  expect(homeMoment('tomorrow')).toBeUndefined();
});
