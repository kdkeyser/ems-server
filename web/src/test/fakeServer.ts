import { vi } from 'vitest';
import type { CarState, Charger, ChargingSession, ConfigResponse, EnergyBar, PowerHistory } from '../api';
import type { DeviceKind, ErrorCode, ValidationCode } from '../wire';
import { fakeLive } from './fakeLive';
import schema from './schema.json';

type Account = { id: number; username: string; role: 'admin' | 'user'; password: string; createdAt: number };

const fakeConfig = (): ConfigResponse => ({
  source: 'database',
  version: 1,
  config: {
    grid: { type: 'P1HomeWizard', host: '10.0.0.1' },
    devices: {
      solar: [{ type: 'SMA_Sunny_Boy', name: 'Roof/east', host: '10.0.0.2' }, { type: 'SMA_Sunny_Boy', name: 'Garage', host: '10.0.0.3' }],
      charger: [{ type: 'OCPP', name: 'Carport', host: null, chargingCurrent: { min: 6, max: 32 }, chargePointId: 'CP1', connectorId: 1 }],
      battery: [],
      heatPump: [],
      car: [{ type: 'BMW', name: 'Car', enabled: true, clientId: 'client-1', vin: 'WBA1', brokerHost: 'broker.example', brokerPort: 9000 }],
    },
    strategy: 'SurplusPriority',
    pollIntervalMs: 5000,
    ocpp: {
      enabled: true, heartbeatInterval: 60, connectionTimeout: 77, callTimeoutSeconds: 30,
      acceptUnknownChargePoints: false, acceptUnknownIdTags: true, autoProbeOnBoot: true,
    },
  },
});

const fakeHistory = (): { bars: EnergyBar[]; power: PowerHistory } => ({
  bars: [
    { date: '2026-12-21', solarWh: 5000, gridImportWh: 9000, gridExportWh: 1000, chargerWh: 4000, heatpumpWh: 3000, batteryChargedWh: 2000, batteryDischargedWh: 1000, houseWh: 12000 },
    { date: '2026-12-22', solarWh: null, gridImportWh: null, gridExportWh: null, chargerWh: null, heatpumpWh: null, batteryChargedWh: null, batteryDischargedWh: null, houseWh: null },
  ],
  power: {
    from: 1798239600, to: 1798326000,
    points: [{ ts: 1798239600, gridPower: 400, solarPower: 0, chargerPower: null, heatpumpPower: 300, batteryPower: -200, batteryCharge: 40 }],
  },
});

/** Stands in for the EMS server's /api, with the same status codes and error codes. */
export function fakeServer(signedInAs?: string) {
  let lastCall: string | undefined;
  const server = {
    accounts: [
      { id: 1, username: 'Koen', role: 'admin', password: 'password1', createdAt: 0 },
      { id: 2, username: 'Anna', role: 'user', password: 'password2', createdAt: 0 },
    ] as Account[],
    session: undefined as string | undefined,
    calls: [] as string[],
    bodies: [] as unknown[],
    live: fakeLive(),
    chargers: [
      { id: 'CP1', accepted: true, vendor: 'Acme', model: 'X1', online: true, smartChargingSupported: true, powerReadable: true, connectors: [{ connectorId: 1, status: 'Charging', powerW: 7400 }] },
    ] as Charger[],
    idTags: ['TAG1'],
    acceptsUnknownIdTags: false,
    sessions: [] as ChargingSession[],
    /** Whether the live feed reports a change right after it was requested. */
    confirms: true,
    /** Refuses this call with this error. */
    refuse: undefined as { call: string; status: number; code: ErrorCode } | undefined,
    /** Refuses the next change of the configuration because of these fields. */
    invalid: undefined as { field: string; code: ValidationCode }[] | undefined,
    config: fakeConfig(),
    carState: { type: 'connected' } as CarState,
    history: fakeHistory(),
    offline: false,
    /** Answers this call once, then nothing: the connection dropped. */
    offlineAfter: (call: string) => { lastCall = call; },
    names: () => server.accounts.map((a) => a.username),
    count: (call: string) => server.calls.filter((c) => c === call).length,
  };
  server.session = signedInAs;

  const reply = (status: number, body?: unknown) =>
    new Response(body === undefined ? null : JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
  const error = (status: number, code: ErrorCode) => reply(status, { error: code });

  vi.stubGlobal('fetch', async (path: string, init: RequestInit = {}) => {
    const call = `${init.method ?? 'GET'} ${path}`;
    server.calls.push(call);
    await new Promise((resolve) => setTimeout(resolve, 5));
    if (server.offline) throw new TypeError('Failed to fetch');
    if (call === lastCall) server.offline = true;
    const body = init.body ? JSON.parse(init.body as string) : {};
    if (init.body) server.bodies.push(body);
    if (server.refuse?.call === call) return error(server.refuse.status, server.refuse.code);

    if (call === 'POST /api/login') {
      const account = server.accounts.find((a) => a.username.toLowerCase() === body.username.toLowerCase() && a.password === body.password);
      if (!account) return error(401, 'invalid_credentials');
      server.session = account.username;
    }
    const me = server.accounts.find((a) => a.username === server.session);
    if (!me) return error(401, 'not_signed_in');
    if (call === 'POST /api/login' || call === 'GET /api/me')
      return reply(200, { id: me.id, username: me.username, role: me.role, permissions: me.role === 'admin' ? ['MANAGE_USERS', 'MANAGE_SETUP', 'CHANGE_MODE'] : [] });
    if (call === 'POST /api/logout') { server.session = undefined; return reply(204); }
    if (call === 'PUT /api/me/password') {
      if (body.current !== me.password) return error(422, 'wrong_password');
      if (body.password.length < 8) return error(422, 'password_too_short');
      me.password = body.password;
      return reply(204);
    }
    if (call === 'PUT /api/charging') {
      if (server.confirms) server.live.send({ charging: body });
      return reply(204);
    }
    if (path.startsWith('/api/history/energy')) return reply(200, { bars: server.history.bars });
    if (path.startsWith('/api/history/power')) return reply(200, server.history.power);
    if (me.role !== 'admin') return error(403, 'forbidden');
    if (call === 'PUT /api/mode') {
      if (server.confirms) server.live.send(body);
      return reply(204);
    }
    if (call === 'GET /api/chargers') return reply(200, server.chargers);
    if (call === 'GET /api/sessions') return reply(200, server.sessions);
    if (call === 'GET /api/idtags') return reply(200, { idTags: server.idTags, acceptsUnknown: server.acceptsUnknownIdTags });
    const [, , resource, name, kind, device] = path.split('?')[0]!.split('/').map(decodeURIComponent);
    if (resource === 'config') {
      const { config } = server.config;
      if (name === 'schema') return reply(200, schema);
      if (name === 'car-state') {
        if (init.method !== 'POST') return reply(200, server.carState);
        server.carState = { type: 'connecting' };
        return reply(204);
      }
      if (init.method && init.method !== 'GET') {
        if (server.config.source === 'file') return error(409, 'config_read_only');
        if (!path.endsWith(`?version=${server.config.version}`)) return error(409, 'config_changed');
        if (server.invalid) return reply(422, server.invalid.map((problem) => ({ ...problem, message: 'in English' })));
        if (name === 'grid') config.grid = body;
        if (name === 'settings') Object.assign(config, body);
        if (name === 'devices') {
          const devices = config.devices[kind as DeviceKind];
          const index = device === undefined ? devices.length : devices.findIndex((d) => d.name === device);
          if (index < 0) return error(404, 'device_not_found');
          devices.splice(index, 1, ...(init.method === 'DELETE' ? [] : [body]));
        }
        server.config = { ...server.config, version: server.config.version + 1 };
      }
      return reply(200, server.config);
    }
    if (resource === 'chargers') {
      if (path.endsWith('/accepted')) server.chargers = server.chargers.map((c) => (c.id === name ? { ...c, accepted: body.accepted } : c));
      return reply(204);
    }
    if (resource === 'idtags') {
      server.idTags = server.idTags.filter((tag) => tag !== name);
      if (init.method === 'PUT') server.idTags.push(name!);
      return reply(204);
    }
    if (call === 'GET /api/users') return reply(200, server.accounts.map(({ password: _, ...rest }) => rest));
    if (call === 'POST /api/users') {
      if (server.accounts.some((a) => a.username.toLowerCase() === body.username.toLowerCase())) return error(409, 'username_taken');
      if (body.password.length < 8) return error(422, 'password_too_short');
      server.accounts.push({ id: 10 + server.accounts.length, createdAt: 0, ...body });
      return reply(201, {});
    }
    const id = Number(path.split('/')[3]);
    const target = server.accounts.find((a) => a.id === id);
    if (!target) return error(404, 'user_not_found');
    if (init.method === 'DELETE') { server.accounts = server.accounts.filter((a) => a !== target); return reply(204); }
    target.password = body.password;
    return reply(204);
  });
  return server;
}
