import { act, screen, waitFor, within } from '@testing-library/react';
import { afterEach, describe, expect, test, vi } from 'vitest';
import { fakeServer } from './fakeServer';
import { language, open, row } from './helpers';
import type { ConnectorStatus } from '../wire';

async function setup(prepare: (server: ReturnType<typeof fakeServer>) => void = () => {}) {
  const server = fakeServer('Koen');
  prepare(server);
  const user = open('/charger');
  await screen.findByRole('heading', { name: /Chargers|Laders/ });
  return { server, user };
}
const closed = () => waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());

test('a normal user is sent home', async () => {
  const server = fakeServer('Anna');
  open('/charger');
  expect(await screen.findByRole('list', { name: 'Energy' })).toBeTruthy();
  expect(server.count('GET /api/chargers')).toBe(0);
});

describe('chargers', () => {
  test('shows what a charger is, does and can do', async () => {
    const { server } = await setup((s) => {
      s.chargers.push({ id: 'CP2', accepted: false, vendor: null, model: null, online: false, smartChargingSupported: false, powerReadable: false, connectors: [] });
    });
    const cp1 = (await row('CP1')).textContent!;
    for (const text of ['Acme X1', 'Online', 'Connector 1: Charging, 7.4 kW']) expect(cp1).toContain(text);
    expect(cp1).not.toContain('cannot');
    const cp2 = (await row('CP2')).textContent!;
    for (const text of ['Offline', 'Not accepted', 'current cannot be limited', 'power cannot be read']) expect(cp2).toContain(text);
    expect(server.chargers).toHaveLength(2);
  });

  test('accepts and revokes', async () => {
    const { server, user } = await setup();
    await user.click(within(await row('CP1')).getByRole('button', { name: 'Revoke' }));
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Revoke' }));
    await closed();
    await user.click(await within(await row('CP1')).findByRole('button', { name: 'Accept' }));
    expect(await within(await row('CP1')).findByRole('button', { name: 'Revoke' })).toBeTruthy();
    expect(server.bodies).toEqual([{ accepted: false }, { accepted: true }]);
  });

  test.each([['Reset', 'reset'], ['Clear limits', 'clear-profiles']])('%s asks first, and explains a failure', async (label, path) => {
    const call = `POST /api/chargers/CP1/${path}`;
    const { server, user } = await setup((s) => { s.refuse = { call, status: 502, code: 'charger_refused' }; });
    await user.click(within(await row('CP1')).getByRole('button', { name: label }));
    expect(server.count(call)).toBe(0);
    const dialog = within(screen.getByRole('dialog'));
    await user.click(dialog.getByRole('button', { name: label }));
    expect(await dialog.findByText(/refused to do this/)).toBeTruthy();
    server.refuse = undefined;
    await user.click(dialog.getByRole('button', { name: label }));
    await closed();
    expect(server.count(call)).toBe(2);
  });

  test('says how to connect the first one', async () => {
    await setup((s) => { s.chargers = []; });
    expect(await screen.findByText(/No charger has connected yet/)).toBeTruthy();
  });

  test('a connector that has not reported yet has no status', async () => {
    await setup((s) => { s.chargers = [{ ...s.chargers[0]!, connectors: [{ connectorId: 1, status: null, powerW: 2300 }] }]; });
    expect(await screen.findByText(/Status unavailable/)).toBeTruthy();
  });

  test('a charger can not put anything but text on the page', async () => {
    const evil = '<img src=x onerror=alert(1)>/../..';
    const { server, user } = await setup((s) => {
      s.chargers = [{ ...s.chargers[0]!, id: evil, vendor: '<script>alert(1)</script>', connectors: [{ connectorId: 1, status: '<b>x</b>' as ConnectorStatus, powerW: null }] }];
      s.idTags = [evil];
      s.sessions = [{ id: 1, chargerId: evil, idTag: evil, startedAt: 0, stoppedAt: 1, energyWh: 1 }];
    });
    await waitFor(() => expect(screen.getAllByText(evil, { exact: false }).length).toBeGreaterThan(2));
    expect(document.querySelector('img, script, b')).toBeNull();
    await user.click(screen.getByRole('button', { name: 'Reset' }));
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Reset' }));
    await closed();
    expect(server.calls).toContain(`POST /api/chargers/${encodeURIComponent(evil)}/reset`);
  });
});

describe('charge cards', () => {
  test('adds one, once, also on a double click', async () => {
    const { server, user } = await setup();
    await user.type(screen.getByRole('textbox', { name: 'idTag' }), ' a/b 2 ');
    await user.dblClick(screen.getByRole('button', { name: 'Add' }));
    expect(await row('a/b 2')).toBeTruthy();
    expect(server.count('PUT /api/idtags/a%2Fb%202')).toBe(1);
    expect(screen.getByRole<HTMLInputElement>('textbox', { name: 'idTag' }).value).toBe('');
  });

  test('removes one after confirmation', async () => {
    const { server, user } = await setup();
    await user.click(within(await row('TAG1')).getByRole('button', { name: 'Remove' }));
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Remove' }));
    await closed();
    await waitFor(() => expect(screen.queryByText('TAG1')).toBeNull());
    expect(server.idTags).toEqual([]);
    expect(screen.getByText('No charge cards yet.')).toBeTruthy();
  });

  test('says so when any card may charge, also when removing one', async () => {
    const { user } = await setup((s) => { s.acceptsUnknownIdTags = true; });
    expect(await screen.findByText(/any card can start charging/)).toBeTruthy();
    expect(screen.queryByText(/^These cards/)).toBeNull();
    await user.click(within(await row('TAG1')).getByRole('button', { name: 'Remove' }));
    expect(within(screen.getByRole('dialog')).getByText(/can still start charging/)).toBeTruthy();
  });

  test('explains a refusal and keeps what was typed', async () => {
    const { user } = await setup((s) => { s.refuse = { call: 'PUT /api/idtags/EMS', status: 409, code: 'reserved_id_tag' }; });
    await user.type(screen.getByRole('textbox', { name: 'idTag' }), 'EMS');
    await user.click(screen.getByRole('button', { name: 'Add' }));
    expect(await screen.findByText(/The EMS uses this idTag itself/)).toBeTruthy();
    expect(screen.getByRole<HTMLInputElement>('textbox', { name: 'idTag' }).value).toBe('EMS');
  });
});

test('lists the last sessions', async () => {
  await setup((s) => {
    s.sessions = [
      { id: 2, chargerId: 'CP1', idTag: null, startedAt: Date.UTC(2026, 11, 26, 12), stoppedAt: null, energyWh: null },
      { id: 1, chargerId: 'CP1', idTag: 'TAG9', startedAt: Date.UTC(2026, 11, 24, 12), stoppedAt: Date.UTC(2026, 11, 24, 14), energyWh: 7456 },
    ];
  });
  const [running, finished] = (await within(await screen.findByRole('table')).findAllByRole('row')).slice(1).map((r) => r.textContent!);
  expect(running).toContain('Running');
  expect(finished).toContain('7.5 kWh');
  expect(finished).toContain('TAG9');
  expect(finished).toContain('24 Dec 2026');
});

describe('keeping up to date', () => {
  afterEach(() => { vi.useRealTimers(); });

  test('refreshes every 10 seconds, and keeps the old data when that fails', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const { server } = await setup();
    await row('CP1');
    server.chargers = [{ ...server.chargers[0]!, online: false }];
    await act(() => vi.advanceTimersByTimeAsync(10_100));
    expect((await row('CP1')).textContent).toContain('Offline');
    server.offline = true;
    await act(() => vi.advanceTimersByTimeAsync(10_100));
    expect(await screen.findByText("The server can't be reached.")).toBeTruthy();
    expect(await row('CP1')).toBeTruthy();
    server.offline = false;
    await act(() => vi.advanceTimersByTimeAsync(10_100));
    await waitFor(() => expect(screen.queryByText("The server can't be reached.")).toBeNull());
  });
});

test('in Dutch', async () => {
  language('nl-BE');
  await setup((s) => { s.sessions = [{ id: 1, chargerId: 'CP1', idTag: null, startedAt: 0, stoppedAt: 1, energyWh: 7456 }]; });
  await screen.findByText('CP1');
  const page = document.body.textContent!;
  for (const text of ['Laadpassen', 'Laadsessies', '7,5 kWh', 'Limieten wissen', 'Intrekken']) expect(page).toContain(text);
});
