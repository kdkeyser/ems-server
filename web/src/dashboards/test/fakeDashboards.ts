import { vi } from 'vitest';
import { fakeServer } from '../../test/fakeServer';
import type { Wire } from '../../wire';
import type { ChartData, Content, Dashboard, DashboardBody, DashboardErrorCode, Period, QueryPeriod } from '../types';
import { heatmap, overTime } from './wire';

export const chart = (id: number, title: string, content: Partial<Content> = {}) => ({
  id, title, wide: false, period: null,
  content: { type: 'over_time', measurements: ['solar'], calculation: 'average', step: 'auto', style: 'lines', stacked: false, ...content } as Content,
});

/** The shared fake server, with this feature's addresses added to it. */
export function fakeDashboards(who: string) {
  const shared = fakeServer(who);
  const others = globalThis.fetch;
  const fake = {
    shared,
    stored: [] as (DashboardBody & { id: number; version: number; owner: string })[],
    queries: [] as { content: Content; period: QueryPeriod }[],
    /** Refuses requests to this address. */
    refuse: undefined as { call: string; code: DashboardErrorCode } | undefined,
    /** How long the answer to a query takes. */
    delay: (_: Content) => 0,
    empty: false,
    /** Queries of which the answer was no longer wanted. */
    cancelled: 0,
    add: (owner: string, name: string, change: Partial<DashboardBody> = {}) => {
      const made = { id: fake.stored.length + 1, version: 1, owner, name, shared: false, period: { type: 'relative', range: 'today' } as Period, charts: [], ...change };
      fake.stored.push(made);
      return made;
    },
  };
  const reply = (status: number, body?: unknown) => new Response(body === undefined ? null : JSON.stringify(body), { status });
  const seen = (d: (typeof fake.stored)[number]): Dashboard => ({ ...d, mine: d.owner === who });

  vi.stubGlobal('fetch', async (path: string, init: RequestInit = {}) => {
    if (!path.startsWith('/api/dashboards')) return others(path, init);
    const call = `${init.method ?? 'GET'} ${path.replace('/api/dashboards', '')}`;
    const body = init.body ? JSON.parse(init.body as string) : undefined;
    await new Promise((resolve, reject) => {
      let waiting = true;
      setTimeout(() => { waiting = false; resolve(undefined); }, call === 'POST /query' ? fake.delay(body.content) : 1);
      init.signal?.addEventListener('abort', () => { if (waiting) fake.cancelled++; reject(init.signal!.reason); });
    });
    if (!shared.session) return reply(401, { error: 'not_signed_in' });
    if (fake.refuse?.call === call) return reply(409, { error: fake.refuse.code });
    if (call === 'POST /query') {
      fake.queries.push(body);
      const n = body.content.type === 'heatmap' ? 7 : body.content.measurements.length;
      const values = Array.from({ length: n }, () => Array(body.content.type === 'heatmap' ? 24 : 2).fill(fake.empty ? null : 1500));
      // What the server really sent (wire.ts), with a value for everything that was asked for.
      return reply(200, { ...(body.content.type === 'heatmap' ? heatmap : overTime), values } satisfies Wire<ChartData>);
    }
    if (call === 'GET ') return reply(200, fake.stored.map(seen).filter((d) => d.mine || d.shared));
    if (call === 'POST ') return reply(201, seen(fake.add(who, body.name, body)));
    const id = Number(/\/(\d+)/.exec(call)?.[1]);
    const found = fake.stored.find((d) => d.id === id);
    if (!found) return reply(404, { error: 'dashboard_not_found' });
    if (init.method === 'DELETE') { fake.stored = fake.stored.filter((d) => d !== found); return reply(204); }
    if (init.method === 'PUT') {
      if (!path.endsWith(`?version=${found.version}`)) return reply(409, { error: 'dashboard_changed' });
      Object.assign(found, body, { version: found.version + 1 });
    }
    return reply(200, seen(found));
  });
  return fake;
}
