import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest';
import { offline, online } from './fakeLive';
import { fakeServer } from './fakeServer';
import { language, open } from './helpers';

const CHARGE = 'PUT /api/charging';
const MODE = 'PUT /api/mode';

async function home(who = 'Anna', prepare: (server: ReturnType<typeof fakeServer>) => void = () => {}) {
  const server = fakeServer(who);
  prepare(server);
  const user = open('/');
  await screen.findByRole('list', { name: /Energy|Energie/ });
  return { server, live: server.live, user };
}

const node = (name: string) => within(screen.getByRole('list', { name: 'Energy' })).getByRole('listitem', { name });
const button = (name: string | RegExp) => screen.getByRole<HTMLButtonElement>('button', { name });
const slider = () => screen.getByRole<HTMLInputElement>('slider');
/** jsdom has no PointerEvent of its own that carries a position. */
const pointer = (type: string, target: Element, clientX: number) =>
  fireEvent(target, Object.assign(new MouseEvent(type, { bubbles: true, cancelable: true, button: 0, buttons: type === 'pointerup' ? 0 : 1, clientX, clientY: 5 }), { pointerId: 1, pointerType: 'mouse' }));
const charging = { mode: 'FIXED', fixedAmps: 16, charging: true } as const;

describe('energy', () => {
  test('says in words where power comes from and goes to', async () => {
    const { live } = await home();
    expect(node('Solar').textContent).toContain('3.2 kWproducing');
    expect(node('Grid').textContent).toContain('950 Wexport');
    expect(node('Battery').textContent).toContain('1.4 kWcharging');
    expect(node('Battery').textContent).toContain('64%');
    expect(node('Heat pump').textContent).toContain('350 Wusing');
    // 3200 from the roof, minus 950 to the grid and 1400 into the battery.
    expect(node('House').textContent).toContain('850 W');
    live.status({ totalSolarW: 0, gridW: 950, batteryW: -1400 });
    expect(node('Solar').textContent).toContain('0 W');
    expect(node('Solar').textContent).not.toContain('producing');
    expect(node('Grid').textContent).toContain('950 Wimport');
    expect(node('Battery').textContent).toContain('1.4 kWdischarging');
  });

  test('says when the heat pump was asked to store solar heat', async () => {
    const { live } = await home();
    expect(node('Heat pump').textContent).not.toContain('storing heat');
    live.send({ storingHeat: true });
    expect(node('Heat pump').textContent).toContain('350 Wusingstoring heat');
  });

  test('shows only the devices there are', async () => {
    const { live } = await home();
    live.status({ devices: [online('Grid meter', 'grid')], totalSolarW: null, batteryW: null, gridW: 400 });
    expect(screen.queryByRole('listitem', { name: 'Solar' })).toBeNull();
    expect(screen.queryByRole('listitem', { name: 'Battery' })).toBeNull();
    expect(node('House').textContent).toContain('400 W');
  });

  test('marks what is offline instead of showing a number', async () => {
    const { live } = await home();
    live.status({ devices: [offline('Grid meter', 'grid'), online('Roof', 'solar'), offline('Garage', 'solar'), offline('battery', 'battery')], gridW: null, batteryW: null, batteryCharge: null });
    expect(node('Grid').textContent).toContain('Offline');
    expect(node('Battery').textContent).toContain('Offline');
    expect(node('Solar').textContent).toContain('3.2 kW');
    expect(node('Solar').textContent).toContain('Offline: Garage');
    expect(node('House').textContent).toContain('—');
  });

  test('waits for the first measurements', async () => {
    const server = fakeServer('Anna');
    server.live.state = { ...server.live.state, status: null };
    open('/');
    expect(await screen.findByText('Waiting for data…')).toBeTruthy();
  });
});

describe('solar power to spare', () => {
  const drawing = () => screen.getByRole('list', { name: /Energy|Energie/ }).parentElement!;
  const looks = () => [drawing().dataset.spare, drawing().children[1]!.textContent];

  test('is said by the color behind the drawing, and by a line below it', async () => {
    const { live } = await home();
    live.status({ spare: { type: 'known', watts: 3400, level: 'excess' } });
    expect(looks()).toEqual(['excess', '3.4 kW net production']);
    live.status({ spare: { type: 'known', watts: -400, level: 'balanced' } });
    expect(looks()).toEqual(['balanced', 'Solar power and use are about equal']);
    live.status({ spare: { type: 'known', watts: -1800, level: 'short' } });
    expect(looks()).toEqual(['short', '1.8 kW net consumption']);
    live.status({ spare: { type: 'unknown' } });
    expect(looks()).toEqual(['unknown', 'Unknown whether there is solar power to spare']);
  });

  test('is unknown once the connection is lost', async () => {
    const { live } = await home();
    live.status({ spare: { type: 'known', watts: 3400, level: 'excess' } });
    live.refusing = true;
    live.drop();
    await waitFor(() => expect(looks()[0]).toBe('unknown'));
    expect(node('Solar').textContent).toContain('3.2 kW');
  });

  test('is not mentioned in a house without solar panels', async () => {
    const { live } = await home();
    live.status({ spare: null });
    expect(drawing().dataset.spare).toBeUndefined();
    expect(drawing().textContent).not.toMatch(/solar power|spare/);
  });

  test('in Dutch', async () => {
    language('nl-BE');
    const { live } = await home();
    live.status({ spare: { type: 'known', watts: 3400, level: 'excess' } });
    expect(looks()[1]).toBe('3,4 kW netto productie');
    live.status({ spare: { type: 'known', watts: -1800, level: 'short' } });
    expect(looks()[1]).toBe('1,8 kW netto verbruik');
  });
});

describe('the highest quarter-hour of the month', () => {
  const month = { monthW: 3900, monthAt: Date.parse('2026-12-08T19:15:00Z') };
  const warning = () => screen.queryByRole('status')?.textContent;

  test('is below the drawing, with a warning only when a new one is coming', async () => {
    const { live } = await home();
    expect(screen.queryByText(/this month/)).toBeNull();
    live.status({ peak: { ...month, expectedW: null } });
    expect(screen.getByText('Highest quarter-hour this month: 3.9 kW, 8 December at 20:15')).toBeTruthy();
    expect(warning()).toBeFalsy();
    live.status({ peak: { ...month, expectedW: 4600 } });
    expect(warning()).toContain('Heading for a new monthly peak: 4.6 kW');
    expect(screen.getByText(/^Highest quarter-hour this month: 3.9 kW/)).toBeTruthy();
  });

  test('a warning from before the connection was lost is gone', async () => {
    const { live } = await home();
    live.status({ peak: { ...month, expectedW: 4600 } });
    live.refusing = true;
    live.drop();
    await waitFor(() => expect(warning()).toBeFalsy());
    expect(screen.getByText(/^Highest quarter-hour this month/)).toBeTruthy();
  });

  test('in Dutch, and without a time', async () => {
    language('nl-BE');
    const { live } = await home();
    live.status({ peak: { ...month, expectedW: 4600 } });
    expect(warning()).toContain('Op weg naar een nieuwe maandpiek: 4,6 kW');
    expect(screen.getByText(/^Hoogste kwartier deze maand: 3,9 kW, 8 december.* 20:15$/)).toBeTruthy();
    live.status({ peak: { monthW: 0, monthAt: null, expectedW: null } });
    expect(screen.getByText('Hoogste kwartier deze maand: 0 W')).toBeTruthy();
  });
});

describe('charging, as a normal user', () => {
  test('starts with the chosen mode and current', async () => {
    const { server, user } = await home();
    await user.click(button('Fixed power'));
    fireEvent.change(slider(), { target: { value: 10 } });
    expect(server.count(CHARGE)).toBe(0);
    await user.click(button('Start charging'));
    expect(await screen.findByRole('button', { name: 'Stop charging' })).toBeTruthy();
    expect(server.bodies).toEqual([{ mode: 'FIXED', fixedAmps: 10, charging: true }]);
  });

  test('stops, keeping the mode and current for next time', async () => {
    const { server, live, user } = await home();
    live.send({ charging: { ...charging, mode: 'SOLAR' } });
    await user.click(button('Stop charging'));
    await screen.findByRole('button', { name: 'Start charging' });
    expect(server.bodies).toEqual([{ mode: 'SOLAR', fixedAmps: 16, charging: false }]);
  });

  test('changes a running session at once', async () => {
    const { server, live, user } = await home();
    live.send({ charging });
    fireEvent.change(slider(), { target: { value: 20 } });
    await waitFor(() => expect(server.bodies).toEqual([{ ...charging, fixedAmps: 20 }]));
    await user.click(button('Solar surplus'));
    await waitFor(() => expect(server.bodies[1]).toEqual({ mode: 'SOLAR', fixedAmps: 20, charging: true }));
    expect(screen.queryByRole('slider')).toBeNull();
  });

  test('sends the last of several quick changes', async () => {
    const { server, live } = await home();
    live.send({ charging });
    for (const value of [17, 18, 19]) fireEvent.change(slider(), { target: { value } });
    await waitFor(() => expect(server.bodies.at(-1)).toEqual({ ...charging, fixedAmps: 19 }));
    await waitFor(() => expect(slider().value).toBe('19'));
  });

  test('a stored current of 0 A starts at the minimum, and can be stopped', async () => {
    const { server, live, user } = await home();
    live.send({ charging: { mode: 'FIXED', fixedAmps: 0, charging: false } });
    expect(slider().value).toBe('6');
    await user.click(button('Start charging'));
    await screen.findByRole('button', { name: 'Stop charging' });
    live.send({ charging: { mode: 'FIXED', fixedAmps: 0, charging: true } });
    await user.click(button('Stop charging'));
    await screen.findByRole('button', { name: 'Start charging' });
    expect(server.bodies.map((b) => (b as typeof charging).charging)).toEqual([true, false]);
    expect((server.bodies[0] as typeof charging).fixedAmps).toBe(6);
  });

  test("follows the charger's own range", async () => {
    const { live } = await home();
    live.send({ charging, amps: { min: 8, max: 13 } });
    expect([slider().min, slider().max, slider().value]).toEqual(['8', '13', '13']);
  });

  test('shows a change made by someone else', async () => {
    const { live, user } = await home();
    await user.click(button('Fixed power'));
    live.send({ charging: { ...charging, fixedAmps: 25 } });
    expect(slider().value).toBe('25');
    expect(button('Stop charging')).toBeTruthy();
  });

  test('a change by someone else does not move a slider being dragged', async () => {
    const { server, live } = await home();
    live.send({ charging });
    const track = slider().closest<HTMLElement>('.MuiSlider-root')!;
    vi.spyOn(track, 'getBoundingClientRect').mockReturnValue({ left: 0, width: 260, top: 0, height: 10, bottom: 10, right: 260, x: 0, y: 0, toJSON: () => '' });
    pointer('pointerdown', track, 40);
    pointer('pointermove', document.body, 50);
    expect(slider().value).toBe('11');
    live.send({ charging: { ...charging, fixedAmps: 25 } });
    expect(slider().value).toBe('11');
    expect(server.count(CHARGE)).toBe(0);
    pointer('pointerup', document.body, 50);
    await waitFor(() => expect(server.bodies).toEqual([{ ...charging, fixedAmps: 11 }]));
  });

  test('a drag cut off by a lost connection does not leave a wrong current behind', async () => {
    const { live } = await home();
    live.send({ charging });
    fireEvent.pointerDown(slider());
    const track = slider().closest<HTMLElement>('.MuiSlider-root')!;
    vi.spyOn(track, 'getBoundingClientRect').mockReturnValue({ left: 0, width: 260, top: 0, height: 10, bottom: 10, right: 260, x: 0, y: 0, toJSON: () => '' });
    pointer('pointerdown', track, 50);
    expect(slider().value).toBe('11');
    live.drop();
    await waitFor(() => expect(screen.queryByRole('alert')).toBeNull(), { timeout: 3_000 });
    live.send({ charging: { ...charging, fixedAmps: 25 } });
    expect(slider().value).toBe('25');
  });

  test('explains a refusal and shows the real state again', async () => {
    const { server, live } = await home('Anna', (s) => { s.refuse = { call: CHARGE, status: 422, code: 'current_out_of_range' }; });
    live.send({ charging });
    fireEvent.change(slider(), { target: { value: 20 } });
    expect(await screen.findByText(/outside what the charger allows/)).toBeTruthy();
    expect(slider().value).toBe('16');
    expect(server.count(CHARGE)).toBe(1);
  });

  test('needs a car, unless the charger can not tell', async () => {
    const { live } = await home();
    live.status({ chargerConnection: 'NotConnected' });
    expect(screen.getByText('Not plugged in')).toBeTruthy();
    expect(screen.queryByRole('button', { name: /charging/ })).toBeNull();
    live.status({ chargerConnection: 'Unknown' });
    expect(button('Start charging')).toBeTruthy();
    expect(button('Start charging').disabled).toBe(false);
  });

  test('an unavailable charger can not be started or set, but told to stop for when it is back', async () => {
    const { server, live, user } = await home();
    live.send({ charging: { ...charging, charging: false } });
    live.status({ chargerConnection: null, chargerW: null });
    expect(screen.getByText('Status unavailable')).toBeTruthy();
    for (const name of ['Start charging', 'Solar surplus', 'Fixed power']) expect(button(name).disabled, name).toBe(true);
    expect(slider().disabled).toBe(true);
    live.send({ charging });
    expect(slider().disabled).toBe(true);
    await user.click(button('Stop charging'));
    await waitFor(() => expect(server.bodies).toEqual([{ ...charging, charging: false }]));
  });

  test('says what the car is doing', async () => {
    const { live } = await home();
    expect(screen.getByText('Plugged in — not charging')).toBeTruthy();
    live.send({ charging });
    expect(screen.getByText('Session active — car not drawing')).toBeTruthy();
    live.status({ chargerConnection: 'Charging', chargerW: 0, chargerChange: 'starting' });
    expect(screen.getByText('Starting to charge — this can take about a minute')).toBeTruthy();
    live.status({ chargerConnection: 'Charging', chargerW: 7400, chargerChange: 'stopping' });
    expect(screen.getByText('Stopping — this can take about a minute')).toBeTruthy();
    live.status({ chargerConnection: 'Charging', chargerW: 0, chargerChange: null });
    expect(screen.getByText('Session active — car not drawing')).toBeTruthy();
    live.status({ chargerConnection: 'Charging', chargerW: 7400 });
    expect(screen.getByText('Charging — 7.4 kW')).toBeTruthy();
  });

  test("shows the car's battery with its age", async () => {
    const { live } = await home();
    expect(screen.queryByText(/Car battery/)).toBeNull();
    live.send({ car: { soc: 64, updatedAt: Date.now() } });
    expect(screen.getByText('Car battery: 64%')).toBeTruthy();
    live.send({ car: { soc: 64, updatedAt: Date.now() - 3 * 3_600_000 } });
    expect(screen.getByText('Car battery: 64% (3 hours ago)')).toBeTruthy();
  });

  test('without a charger there is nothing about charging', async () => {
    const { live } = await home();
    live.send({ amps: null });
    expect(screen.queryByRole('region', { name: 'Charging' })).toBeNull();
  });

  test('manual mode leaves only fixed power, and says why', async () => {
    const { server, live, user } = await home();
    live.send({ mode: 'MANUAL' });
    expect(button('Solar surplus').disabled).toBe(true);
    expect(screen.getByText(/only fixed power applies/)).toBeTruthy();
    await user.click(button('Start charging'));
    await screen.findByRole('button', { name: 'Stop charging' });
    expect(server.bodies).toEqual([{ mode: 'FIXED', fixedAmps: 16, charging: true }]);
  });
});

describe('waiting for the EMS to confirm', () => {
  beforeEach(() => { vi.useFakeTimers({ shouldAdvanceTime: true }); });
  afterEach(() => { vi.useRealTimers(); });

  test('nothing else can be changed meanwhile, so a stop is never undone by accident', async () => {
    const { server, live } = await home('Anna', (s) => { s.confirms = false; });
    live.send({ charging });
    fireEvent.click(button('Stop charging'));
    expect([slider().disabled, button('Solar surplus').disabled, button('Fixed power').disabled]).toEqual([true, true, true]);
    await act(() => vi.advanceTimersByTimeAsync(100));
    expect(server.bodies).toEqual([{ ...charging, charging: false }]);
    live.send({ charging: { ...charging, charging: false } });
    expect(slider().disabled).toBe(false);
  });

  test('the button shows progress until the live feed agrees, or 30 seconds passed', async () => {
    const { live } = await home('Anna', (s) => { s.confirms = false; });
    fireEvent.click(button('Start charging'));
    expect(button('Starting…').disabled).toBe(true);
    await act(() => vi.advanceTimersByTimeAsync(5_000));
    live.send({ charging: { ...charging, mode: 'SOLAR' } });
    expect(button('Stop charging').disabled).toBe(false);

    fireEvent.click(button('Stop charging'));
    await act(() => vi.advanceTimersByTimeAsync(20_000));
    live.send();
    expect(button('Stopping…').disabled).toBe(true);
    await act(() => vi.advanceTimersByTimeAsync(10_100));
    expect(button('Stop charging').disabled).toBe(false);
  });
});

describe('mode', () => {
  test('a normal user sees nothing about it', async () => {
    await home();
    expect(button('Start charging')).toBeTruthy();
    expect(screen.queryByRole('region', { name: 'EMS mode' })).toBeNull();
    expect(screen.queryByRole('button', { name: /Automatic|Manual/ })).toBeNull();
  });

  test('an admin confirms manual, but not automatic', async () => {
    const { server, user } = await home('Koen');
    expect(button('Automatic').getAttribute('aria-pressed')).toBe('true');
    await user.click(button('Manual'));
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Cancel' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    expect(server.count(MODE)).toBe(0);

    await user.click(button('Manual'));
    await user.click(button('Switch to manual'));
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    expect(button('Manual').getAttribute('aria-pressed')).toBe('true');
    await user.click(button('Automatic'));
    await waitFor(() => expect(server.bodies).toEqual([{ mode: 'MANUAL' }, { mode: 'AUTO' }]));
  });
});

describe('connection', () => {
  test('says when it is lost, and blocks the controls until it is back', async () => {
    const { live } = await home('Koen');
    expect(screen.queryByRole('alert')).toBeNull();
    live.refusing = true;
    live.drop();
    expect(screen.getByRole('alert').textContent).toMatch(/No connection/);
    expect(node('Solar').textContent).toContain('3.2 kW');
    for (const name of ['Start charging', 'Solar surplus', 'Fixed power', 'Automatic', 'Manual']) expect(button(name).disabled, name).toBe(true);
    live.refusing = false;
    await waitFor(() => expect(screen.queryByRole('alert')).toBeNull(), { timeout: 3_000 });
    expect(button('Start charging').disabled).toBe(false);
  });

  test('shows that it is loading, and also when that fails', async () => {
    const server = fakeServer('Anna');
    server.live.silent = true;
    open('/');
    expect(await screen.findByRole('progressbar')).toBeTruthy();
    expect(screen.queryByRole('alert')).toBeNull();
    server.live.drop();
    expect(screen.getByRole('alert').textContent).toMatch(/No connection/);
  });
});

test('in Dutch', async () => {
  language('nl-BE');
  const { live } = await home('Koen');
  live.send({ mode: 'MANUAL', charging, car: { soc: 64, updatedAt: Date.now() - 3 * 3_600_000 } });
  const page = document.body.textContent!;
  for (const text of ['3,2 kW', 'Net', 'export', 'Warmtepomp', 'Opladen stoppen', 'Zonne-overschot', 'Vaste stroom', 'Accuniveau auto: 64% (3 uur geleden)', 'Automatisch'])
    expect(page).toContain(text);
});
