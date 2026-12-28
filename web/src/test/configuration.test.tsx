import { screen, waitFor, within } from '@testing-library/react';
import { describe, expect, test } from 'vitest';
import { fakeServer } from './fakeServer';
import { language, open } from './helpers';

async function setup(change: (server: ReturnType<typeof fakeServer>) => void = () => {}) {
  const server = fakeServer('Koen');
  change(server);
  const user = open('/configuration');
  await screen.findByText('10.0.0.1');
  return { server, user };
}
const section = (name: string) => within(screen.getByRole('region', { name }));
const device = (name: string) => within(screen.getByRole('group', { name }));
const dialog = async () => within(await screen.findByRole('dialog'));
const closed = () => waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());

describe('devices', () => {
  test('adds a device', async () => {
    const { server, user } = await setup();
    await user.click(section('Solar inverters').getByRole('button', { name: 'Add' }));
    const form = await dialog();
    await user.type(form.getByRole('textbox', { name: /^Name/ }), 'Barn');
    await user.type(form.getByRole('textbox', { name: /^IP address/ }), '10.0.0.4');
    await user.dblClick(form.getByRole('button', { name: 'Save' }));
    await closed();
    expect(device('Barn').getByText('10.0.0.4')).toBeTruthy();
    expect(server.config.config.devices.solar.at(-1)).toEqual({ type: 'SMA_Sunny_Boy', name: 'Barn', host: '10.0.0.4' });
    expect(server.count('POST /api/config/devices/solar?version=1')).toBe(1);
  });

  test('renames a device, also one with a slash in its name', async () => {
    const { server, user } = await setup();
    await user.click(device('Roof/east').getByRole('button', { name: 'Change' }));
    const name = (await dialog()).getByRole('textbox', { name: /^Name/ });
    await user.clear(name);
    await user.type(name, 'Roof');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await closed();
    expect(server.calls).toContain('PUT /api/config/devices/solar/Roof%2Feast?version=1');
    expect(server.config.config.devices.solar.map((d) => d.name)).toEqual(['Roof', 'Garage']);
    expect(device('Roof').getByText('10.0.0.2')).toBeTruthy();
  });

  test('removes a device only after confirming, and says what that means', async () => {
    const { server, user } = await setup();
    await user.click(device('Carport').getByRole('button', { name: 'Remove' }));
    let form = await dialog();
    expect(form.getByText('Remove Carport?')).toBeTruthy();
    expect(form.getByText(/The EMS stops controlling this charger/)).toBeTruthy();
    await user.click(form.getByRole('button', { name: 'Cancel' }));
    await closed();
    expect(server.config.config.devices.charger).toHaveLength(1);
    await user.click(device('Carport').getByRole('button', { name: 'Remove' }));
    form = await dialog();
    await user.click(form.getByRole('button', { name: 'Remove' }));
    await closed();
    expect(screen.queryByRole('group', { name: 'Carport' })).toBeNull();
    expect(server.config.config.devices.charger).toEqual([]);
  });

  test('only solar inverters can be more than one', async () => {
    await setup();
    const canAdd = (name: string) => section(name).queryByRole('button', { name: 'Add' }) !== null;
    expect(['Solar inverters', 'Charger', 'Battery', 'Heat pump', 'Car'].map(canAdd)).toEqual([true, false, true, true, false]);
  });
});

describe('problems', () => {
  async function saveInvalid(field: string, code: 'required' | 'duplicate_name' | 'bad_range') {
    const { server, user } = await setup((s) => { s.invalid = [{ field, code }]; });
    await user.click(device('Garage').getByRole('button', { name: /Change|Wijzigen/ }));
    const form = await dialog();
    const host = form.getByRole('textbox', { name: /^IP/ });
    await user.type(host, '9');
    await user.click(form.getByRole('button', { name: /Save|Opslaan/ }));
    await form.findByText(/not valid|klopt niet/);
    expect(host).toHaveProperty('value', '10.0.0.39');
    return { server, user, form, host };
  }

  test('are shown at their field, and what was typed stays', async () => {
    const { server, user, form, host } = await saveInvalid('devices.solar[1].host', 'required');
    expect(host.getAttribute('aria-invalid')).toBe('true');
    expect(form.getByText('Fill this in.')).toBeTruthy();
    server.invalid = undefined;
    await user.click(form.getByRole('button', { name: 'Save' }));
    await closed();
    expect(server.config.config.devices.solar[1]).toMatchObject({ host: '10.0.0.39' });
  });

  test('are explained in Dutch', async () => {
    language('nl');
    const { form } = await saveInvalid('devices.solar[1].host', 'required');
    expect(form.getByText('Vul dit in.')).toBeTruthy();
  });

  test('about something else are shown above the form', async () => {
    const { form, host } = await saveInvalid('devices.solar', 'duplicate_name');
    expect(form.getByText('Solar inverters: This name is already in use.')).toBeTruthy();
    expect(host.getAttribute('aria-invalid')).toBe('false');
  });

  test('of another device name that device and field', async () => {
    const { form } = await saveInvalid('devices.charger[0].chargingCurrent', 'bad_range');
    expect(form.getByText('Charger, Charging current: This is outside the allowed range.')).toBeTruthy();
  });

  test('a current that is no number is not sent', async () => {
    const { server, user } = await setup();
    await user.click(device('Carport').getByRole('button', { name: 'Change' }));
    const form = await dialog();
    await user.type(form.getByRole('textbox', { name: /^Lowest/ }), 'x');
    await user.click(form.getByRole('button', { name: 'Save' }));
    expect(await form.findByText('Enter a number.')).toBeTruthy();
    expect(server.calls.filter((call) => call.startsWith('PUT'))).toEqual([]);
  });

  test('a device someone else removed meanwhile is explained, and the list is refreshed', async () => {
    const { server, user } = await setup();
    server.config.config.devices.solar.pop();
    await user.click(device('Garage').getByRole('button', { name: 'Change' }));
    const form = await dialog();
    await user.click(form.getByRole('button', { name: 'Save' }));
    expect(await form.findByText('That device no longer exists.')).toBeTruthy();
    await user.click(form.getByRole('button', { name: 'Cancel' }));
    await closed();
    await waitFor(() => expect(screen.queryByRole('group', { name: 'Garage' })).toBeNull());
  });
});

describe('two admins', () => {
  test('a change made on an old page is refused instead of undoing the other one', async () => {
    const { server, user } = await setup();
    await user.click(section('Settings').getByRole('button', { name: 'Change' }));
    const form = await dialog();
    server.config = { ...server.config, version: 2, config: { ...server.config.config, strategy: 'SimpleGridCompensation' } };
    await user.click(form.getByRole('button', { name: 'Save' }));
    expect(await form.findByText(/Someone else changed the configuration/)).toBeTruthy();
    expect(server.config.config.strategy).toBe('SimpleGridCompensation');
    await user.click(form.getByRole('button', { name: 'Cancel' }));
    await closed();
    expect(await section('Settings').findByText('Battery only')).toBeTruthy();
    await user.click(section('Settings').getByRole('button', { name: 'Change' }));
    await user.click((await dialog()).getByRole('button', { name: 'Save' }));
    await closed();
    expect(server.config.config.strategy).toBe('SimpleGridCompensation');
  });
});

describe('settings', () => {
  test('change the grid meter', async () => {
    const { server, user } = await setup();
    await user.click(section('Grid meter').getByRole('button', { name: 'Change' }));
    const host = (await dialog()).getByRole('textbox', { name: /^IP address/ });
    await user.clear(host);
    await user.type(host, '10.0.0.99');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await closed();
    expect(server.config.config.grid).toEqual({ type: 'P1HomeWizard', host: '10.0.0.99' });
  });

  test('change from where solar power and use no longer count as equal', async () => {
    const { server, user } = await setup();
    await user.click(section('Settings').getByRole('button', { name: 'Change' }));
    const limit = (await dialog()).getByRole('textbox', { name: /^Solar power and use count as equal within \(W\)/ });
    await user.clear(limit);
    await user.type(limit, '1500');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await closed();
    expect(server.config.config.spareFromWatts).toBe(1500);
  });

  test('change from when the peak is worth a warning', async () => {
    const { server, user } = await setup();
    await user.click(section('Settings').getByRole('button', { name: 'Change' }));
    const limit = (await dialog()).getByRole('textbox', { name: /^Warn about a new monthly peak above \(W\)/ });
    await user.clear(limit);
    await user.type(limit, '4000');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await closed();
    expect(server.config.config.peakFromWatts).toBe(4000);
  });

  test('change how the server talks to chargers, in a section of its own below the charger', async () => {
    const { server, user } = await setup((s) => { s.config.config.spareFromWatts = 1500; });
    const name = 'Charger connection (OCPP)';
    const titles = screen.getAllByRole('heading', { level: 2 }).map((h) => h.textContent);
    expect(titles.slice(titles.indexOf(name) - 1, titles.indexOf(name) + 2)).toEqual(['Charger', name, 'Battery']);
    expect(section('Settings').queryByText(/OCPP|Charger reports in/)).toBeNull();
    const before = structuredClone(server.config.config);

    await user.click(section(name).getByRole('button', { name: 'Change' }));
    const form = await dialog();
    expect(form.queryByText(/Time between readings/)).toBeNull();
    const wait = form.getByRole('textbox', { name: /^Wait for an answer at most/ });
    await user.clear(wait);
    await user.type(wait, '20');
    server.invalid = [{ field: 'ocpp.callTimeoutSeconds', code: 'bad_range' }];
    await user.click(form.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(wait.getAttribute('aria-invalid')).toBe('true'));
    server.invalid = undefined;
    await user.click(form.getByRole('button', { name: 'Save' }));
    await closed();
    expect(server.config.config).toEqual({ ...before, ocpp: { ...before.ocpp, callTimeoutSeconds: 20 } });
  });

  test('the other settings leave the connection to chargers alone', async () => {
    const { server, user } = await setup();
    const { ocpp } = structuredClone(server.config.config);
    await user.click(section('Settings').getByRole('button', { name: 'Change' }));
    const form = await dialog();
    expect(form.queryByText(/Charger reports in/)).toBeNull();
    await user.click(form.getByRole('button', { name: 'Save' }));
    await closed();
    expect(server.config.config.ocpp).toEqual(ocpp);
  });

  test('from a file are all visible, and nothing can be changed', async () => {
    await setup((s) => { s.config.source = 'file'; });
    expect(screen.getByText(/config\.yaml/)).toBeTruthy();
    for (const value of ['10.0.0.2', '10.0.0.3', 'CP1', 'WBA1', '32', '5000', 'broker.example']) expect(screen.getAllByText(value).length).toBeGreaterThan(0);
    expect(screen.queryByRole('button', { name: /Add|Change|Remove/ })).toBeNull();
  });
});

describe('the car', () => {
  test('shows the approval BMW asks for', async () => {
    await setup((s) => { s.carState = { type: 'approval_needed', url: 'https://bmw.example/approve', code: 'AB-12', expiresAt: Date.now() + 600_000 }; });
    const link = await screen.findByRole('link', { name: /bmw\.example/ });
    expect(link.getAttribute('href')).toBe('https://bmw.example/approve');
    expect(link.getAttribute('rel')).toContain('noopener');
    expect(screen.getByText('AB-12')).toBeTruthy();
  });

  test('asks again after an approval expired, also when nothing else can be changed', async () => {
    const { server, user } = await setup((s) => { s.config.source = 'file'; s.carState = { type: 'failed', reason: 'approval_expired' }; });
    expect(await screen.findByText(/not approved in time/)).toBeTruthy();
    await user.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByText('Connecting to BMW…')).toBeTruthy();
    expect(server.count('POST /api/config/car-state/retry')).toBe(1);
  });

  test('says that there is no connection while the server keeps trying', async () => {
    await setup((s) => { s.carState = { type: 'retrying' }; });
    expect(await screen.findByText(/check the BMW server/)).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'Try again' })).toBeNull();
  });

  test('says when it is connected, and asks nothing without a car', async () => {
    const { server, user } = await setup();
    expect(await screen.findByText('Connected to BMW.')).toBeTruthy();
    await user.click(device('Car').getByRole('button', { name: 'Remove' }));
    await user.click((await dialog()).getByRole('button', { name: 'Remove' }));
    await closed();
    expect(screen.queryByText('Connected to BMW.')).toBeNull();
    expect(server.config.config.devices.car).toEqual([]);
  });
});

test('is all in Dutch for a Dutch browser', async () => {
  language('nl-BE');
  await setup();
  expect(screen.getAllByRole('heading').map((h) => h.textContent)).toEqual(
    ['Configuratie', 'Netmeter', 'Zonnepanelen', 'Lader', 'Verbinding met de lader (OCPP)', 'Batterij', 'Warmtepomp', 'Auto', 'Instellingen']);
  expect(await screen.findByText('Verbonden met BMW.')).toBeTruthy();
  expect(section('Instellingen').getByText('Tijd tussen metingen (ms)')).toBeTruthy();
});
