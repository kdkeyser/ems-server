import { act, cleanup, screen, waitFor, within } from '@testing-library/react';
import type { EChartsOption } from 'echarts';
import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest';
import { language, open } from '../../test/helpers';
import { chart, fakeDashboards } from './fakeDashboards';
import { dashboard, list, overTime } from './wire';

// jsdom can't draw; what ECharts makes of the options is checked in options.test.ts.
vi.mock('../EChart', () => ({
  EChart: ({ label, option, onSelect }: { label: string; option: EChartsOption; onSelect?: (first: number, last: number) => void }) => (
    <>
      <div role="img" aria-label={label}>{JSON.stringify(option.series)}</div>
      {onSelect && <button onClick={() => onSelect(1, 1)}>drag in {label}</button>}
    </>
  ),
}));

// Chromium calls the listeners of window in the order they were added, also those for the capture phase; jsdom doesn't.
beforeEach(() => {
  const add = window.addEventListener.bind(window);
  const remove = window.removeEventListener.bind(window);
  vi.spyOn(window, 'addEventListener').mockImplementation((type: string, listener: EventListenerOrEventListenerObject, options?: boolean | EventListenerOptions) => add(type, listener, type === 'popstate' ? true : options));
  vi.spyOn(window, 'removeEventListener').mockImplementation((type: string, listener: EventListenerOrEventListenerObject, options?: boolean | EventListenerOptions) => remove(type, listener, type === 'popstate' ? true : options));
});
afterEach(async () => {
  cleanup();
  await new Promise((resolve) => setTimeout(resolve, 20)); // a step back in the history is taken a moment later
  vi.restoreAllMocks();
});

const button = (name: string) => screen.getByRole<HTMLButtonElement>('button', { name });
const drawings = () => screen.queryAllByRole('img').map((img) => img.getAttribute('aria-label'));
const choose = async (user: ReturnType<typeof open>, field: string, option: string, within_: HTMLElement = document.body) => {
  await user.click(within(within_).getByRole('combobox', { name: field }));
  await user.click(await screen.findByRole('option', { name: option }));
};
const checkbox = (name: string) => screen.getByRole<HTMLInputElement>('checkbox', { name });

describe('from nothing to a saved dashboard', () => {
  test('make one with two charts, save it and find it again', async () => {
    const server = fakeDashboards('Anna');
    const user = open('/');
    await user.click(await screen.findByRole('link', { name: 'Dashboards' }));
    await screen.findByText('There are no dashboards yet.');
    await user.click(button('New dashboard'));
    await user.type(screen.getByRole('textbox', { name: 'Name' }), 'Winter');
    await user.click(button('Create'));

    await user.click(await screen.findByRole('button', { name: 'Add chart' }));
    expect(window.history.state.usr).toBeNull(); // so that reloading later doesn't start editing again
    let form = screen.getByRole('dialog', { name: 'Add chart' });
    await user.click(checkbox('House'));
    await user.click(checkbox('Charger'));
    await choose(user, 'Calculation', 'Energy (kWh)', form);
    await choose(user, 'One point or bar per', 'Day', form);
    await user.click(within(form).getByRole('button', { name: 'Bars' }));
    await user.click(checkbox('Stack on top of each other'));
    await user.click(checkbox('Full width'));
    await user.click(button('Done'));

    await user.click(await screen.findByRole('button', { name: 'Add chart' }));
    form = screen.getByRole('dialog', { name: 'Add chart' });
    await user.click(within(form).getByRole('button', { name: 'Hour by weekday' }));
    await choose(user, 'What to show', 'Heat pump', form);
    await choose(user, 'Period', 'Last 12 months', form);
    await user.type(within(form).getByRole('textbox', { name: 'Title' }), 'When it heats');
    await user.click(button('Done'));

    expect(server.stored[0]!.charts).toEqual([]); // nothing is kept before Save
    await user.click(button('Save'));
    await screen.findByRole('heading', { name: 'Winter' });
    expect(server.stored[0]).toMatchObject({
      name: 'Winter', version: 2, shared: false,
      charts: [
        { id: 1, title: '', wide: true, period: null, content: { type: 'over_time', measurements: ['solar', 'charger'], calculation: 'energy', step: 'day', style: 'bars', stacked: true } },
        { id: 2, title: 'When it heats', wide: false, period: { type: 'relative', range: 'last_12_months' }, content: { type: 'heatmap', measurement: 'heatpump', calculation: 'average' } },
      ],
    });
    await waitFor(() => expect(drawings()).toEqual(['Solar, Charger', 'When it heats']));
    await user.click(screen.getByRole('link', { name: '‹ All dashboards' }));
    expect(await screen.findByRole('link', { name: 'Winter' })).toBeTruthy();
  });

  test('without a name it is explained', async () => {
    const server = fakeDashboards('Anna');
    server.refuse = { call: 'POST ', code: 'name_required' };
    const user = open('/dashboards');
    await user.click(await screen.findByRole('button', { name: 'New dashboard' }));
    await user.click(button('Create'));
    expect(await screen.findByText('Give the dashboard a name.')).toBeTruthy();
  });
});

describe('looking at a dashboard', () => {
  test('another period is for the charts without their own, and is not saved', async () => {
    const server = fakeDashboards('Anna');
    server.add('Anna', 'Mine', { charts: [chart(1, 'A'), { ...chart(2, 'B'), period: { type: 'relative', range: 'yesterday' } }] });
    const user = open('/dashboards?id=1');
    await waitFor(() => expect(drawings()).toEqual(['A', 'B']));
    server.queries.length = 0;
    await choose(user, 'Period', 'This year');
    await waitFor(() => expect(server.queries.map((q) => q.period)).toEqual([{ type: 'relative', range: 'this_year' }]));
    expect(server.stored[0]!.version).toBe(1);
  });

  test("someone else's can be copied but not changed", async () => {
    const server = fakeDashboards('Anna');
    server.add('Koen', 'Heating', { shared: true, charts: [chart(1, 'A')] });
    server.add('Koen', 'Secret');
    const user = open('/dashboards');
    expect((await screen.findByRole('link', { name: /Heating/ })).textContent).toContain('Shared by Koen');
    expect(screen.queryByText('Secret')).toBeNull();
    await user.click(screen.getByRole('link', { name: /Heating/ }));
    await user.click(await screen.findByRole('button', { name: 'Make a copy' }));
    await screen.findByRole('heading', { name: 'Heating (copy)' });
    expect(server.stored[2]).toMatchObject({ owner: 'Anna', shared: false, charts: [chart(1, 'A')] });
    await user.click(screen.getByRole('link', { name: '‹ All dashboards' }));
    await user.click(await screen.findByRole('link', { name: /Shared by Koen/ }));
    await screen.findByRole('heading', { name: 'Heating' });
    expect(screen.queryByRole('button', { name: 'Edit' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Remove' })).toBeNull();
  });

  test('one failing chart leaves the others alone', async () => {
    const server = fakeDashboards('Anna');
    server.add('Anna', 'Mine', { charts: [chart(1, 'A'), { ...chart(2, 'B'), content: { type: 'heatmap', measurement: 'grid', calculation: 'average' } }] });
    server.refuse = { call: 'POST /query', code: 'history_unavailable' };
    const user = open('/dashboards?id=1');
    await waitFor(() => expect(screen.getAllByText(/history database does not answer/)).toHaveLength(2));
    server.refuse = undefined;
    await user.click(screen.getAllByRole('button', { name: 'Try again' })[0]!);
    await waitFor(() => expect(drawings()).toEqual(['A']));
    expect(screen.getAllByText(/history database does not answer/)).toHaveLength(1);
  });

  test('says when there are no readings, or no such dashboard', async () => {
    const server = fakeDashboards('Anna');
    server.add('Anna', 'Mine', { charts: [chart(1, 'A')] });
    server.empty = true;
    open('/dashboards?id=1');
    expect(await screen.findByText('There are no readings for this period.')).toBeTruthy();
  });

  test('an address without a number shows the overview', async () => {
    fakeDashboards('Anna').add('Anna', 'Mine');
    for (const address of ['/dashboards?id=', '/dashboards?id=x', '/dashboards?id=1.5']) {
      open(address);
      expect(await screen.findByRole('link', { name: 'Mine' }), address).toBeTruthy();
      expect(screen.queryByText(/does not exist/)).toBeNull();
      cleanup();
    }
  });

  test('shows what the server really sends: the list, a dashboard and its charts', async () => {
    const server = fakeDashboards('Anna');
    server.stored.push({ ...dashboard, owner: 'Anna' });
    const user = open('/dashboards');
    await user.click(await screen.findByRole('link', { name: new RegExp(list[0].name) }));
    expect(await screen.findByRole('heading', { name: 'Winter' })).toBeTruthy();
    await waitFor(() => expect(drawings()).toEqual(['Sun and house', 'Solar']));
    expect(screen.getByText('A lighter bar is not complete.')).toBeTruthy();
  });

  test('says when it does not exist', async () => {
    fakeDashboards('Anna');
    open('/dashboards?id=99');
    expect(await screen.findByText(/does not exist, or is no longer shared/)).toBeTruthy();
  });

  test('the numbers are there as a table too, in Dutch', async () => {
    language('nl-BE');
    const server = fakeDashboards('Anna');
    server.add('Anna', 'Mine', { charts: [chart(1, 'A')] });
    const user = open('/dashboards?id=1');
    await user.click(await screen.findByText('Als tabel tonen'));
    const rows = within(await screen.findByRole('table')).getAllByRole('row').map((r) => [...r.children].map((c) => c.textContent));
    expect(rows).toEqual([['', 'Zon'], ['do 15 jan 00:00', '1,5 kW'], ['do 15 jan 01:00 (onvolledig)', '1,5 kW']]);
  });

  test('explains the lighter bars, only where there are any', async () => {
    const server = fakeDashboards('Anna');
    server.add('Anna', 'Mine', { charts: [chart(1, 'A', { style: 'bars' }), chart(2, 'B')] });
    open('/dashboards?id=1');
    await waitFor(() => expect(drawings()).toEqual(['A', 'B']));
    expect(screen.getAllByText('A lighter bar is not complete.')).toHaveLength(1);
  });

  test('a step too fine for the chosen period becomes automatic, without changing the chart', async () => {
    const server = fakeDashboards('Anna');
    server.add('Anna', 'Mine', { charts: [chart(1, 'A', { step: 'five_minutes' })] });
    const user = open('/dashboards?id=1');
    const steps = () => server.queries.map((q) => q.content.type === 'over_time' && q.content.step);
    await waitFor(() => expect(steps()).toEqual(['five_minutes']));
    await choose(user, 'Period', 'This year');
    await waitFor(() => expect(steps()).toEqual(['five_minutes', 'auto']));
    await choose(user, 'Period', 'Today');
    await waitFor(() => expect(steps()).toEqual(['five_minutes', 'auto', 'five_minutes']));
  });

  test('zooming in shows that range in every chart over time, and can be undone', async () => {
    const server = fakeDashboards('Anna');
    server.add('Koen', 'Shared', { shared: true, charts: [
      chart(1, 'A', { step: 'day' }), { ...chart(2, 'B'), period: { type: 'relative', range: 'yesterday' } },
      { ...chart(3, 'Map'), content: { type: 'heatmap', measurement: 'grid', calculation: 'average' } },
    ] });
    const user = open('/dashboards?id=1');
    await waitFor(() => expect(drawings()).toEqual(['A', 'B', 'Map']));
    expect(screen.queryByRole('button', { name: 'drag in Map' })).toBeNull();
    server.queries.length = 0;
    await user.click(button('drag in A'));
    const zoom = { type: 'exact', from: overTime.times[1], to: overTime.to }; // 01:00 to 01:30 at home
    await waitFor(() => expect(server.queries.map((q) => q.period)).toEqual([zoom, zoom]));
    expect(server.queries[0]!.content).toMatchObject({ step: 'auto' });
    expect(screen.getByRole('status').textContent).toMatch(/15.*01:00.*01:30/);

    // Once more: the fake always answers with the same hour and a half, so this is the same range again.
    await user.click(button('drag in B'));
    await user.click(button('Back'));
    expect(screen.getByRole('status')).toBeTruthy();
    await user.click(button('drag in B'));
    server.queries.length = 0;
    await user.click(button('Reset'));
    expect(screen.queryByRole('status')).toBeNull();
    await waitFor(() => expect(server.queries.map((q) => q.period)).toEqual([{ type: 'relative', range: 'today' }, { type: 'relative', range: 'yesterday' }]));
    expect(server.stored[0]!.version).toBe(1);
  });

  test('another period ends the zoom', async () => {
    const server = fakeDashboards('Anna');
    server.add('Anna', 'Mine', { charts: [chart(1, 'A')] });
    const user = open('/dashboards?id=1');
    await user.click(await screen.findByRole('button', { name: 'drag in A' }));
    await screen.findByRole('status');
    await choose(user, 'Period', 'This year');
    expect(screen.queryByRole('status')).toBeNull();
    await waitFor(() => expect(server.queries.at(-1)!.period).toEqual({ type: 'relative', range: 'this_year' }));
  });

  test('removing asks first', async () => {
    const server = fakeDashboards('Anna');
    server.add('Anna', 'Mine');
    const user = open('/dashboards?id=1');
    await user.click(await screen.findByRole('button', { name: 'Remove' }));
    expect(server.stored).toHaveLength(1);
    await user.click(within(screen.getByRole('dialog', { name: 'Remove Mine?' })).getByRole('button', { name: 'Remove' }));
    await screen.findByText('There are no dashboards yet.');
    expect(server.stored).toEqual([]);
  });

  test('a session that ended leads to signing in', async () => {
    const server = fakeDashboards('Anna');
    const user = open('/');
    await screen.findByRole('link', { name: 'Dashboards' });
    server.shared.session = undefined;
    await user.click(screen.getByRole('link', { name: 'Dashboards' }));
    expect(await screen.findByRole('button', { name: 'Sign in' })).toBeTruthy();
  });
});

describe('changing a dashboard', () => {
  async function editing(change: Parameters<ReturnType<typeof fakeDashboards>['add']>[2] = { charts: [chart(1, 'A'), chart(2, 'B')] }) {
    const server = fakeDashboards('Anna');
    server.add('Anna', 'Mine', change);
    const user = open('/dashboards');
    await user.click(await screen.findByRole('link', { name: 'Mine' }));
    await user.click(await screen.findByRole('button', { name: 'Edit' }));
    return { server, user };
  }
  const rename = (user: ReturnType<typeof open>) => user.type(screen.getByRole('textbox', { name: 'Name' }), '!');

  test('move, copy and remove charts, and share', async () => {
    const { server, user } = await editing();
    await user.click(screen.getAllByRole('button', { name: 'Move down' })[0]!); // B A
    await user.click(screen.getAllByRole('button', { name: 'Copy chart' })[1]!); // B A A
    await user.click(screen.getAllByRole('button', { name: 'Remove chart' })[0]!); // A A
    await user.click(checkbox('Everyone in the house can view this'));
    await user.click(button('Save'));
    await screen.findByRole('button', { name: 'Edit' });
    expect(server.stored[0]!.charts.map((c) => `${c.title}${c.id}`)).toEqual(['A1', 'A3']);
    expect(server.stored[0]!.shared).toBe(true);
  });

  test('only offers what goes together', async () => {
    const { user } = await editing();
    await user.click(screen.getAllByRole('button', { name: 'Change' })[0]!);
    await user.click(checkbox('Battery level'));
    expect(checkbox('Solar').checked).toBe(false);
    await user.click(screen.getByRole('combobox', { name: 'Calculation' }));
    expect(screen.getAllByRole('option').map((o) => o.textContent)).toEqual(['Average', 'Lowest', 'Highest']);
    await user.click(screen.getByRole('option', { name: 'Average' }));
    await user.click(checkbox('Battery level'));
    expect(button('Done').disabled).toBe(true);
    expect(screen.getByText('Choose what to show.')).toBeTruthy();
  });

  test('a step too fine for a longer period becomes automatic', async () => {
    const { server, user } = await editing({ charts: [chart(1, 'A', { step: 'five_minutes' })] });
    await user.click(button('Change'));
    await choose(user, 'Period', 'This year', screen.getByRole('dialog'));
    await waitFor(() => expect(server.queries.at(-1)).toMatchObject({ content: { step: 'auto' }, period: { range: 'this_year' } }));
  });

  test('an earlier preview that takes long is cancelled', async () => {
    const { server, user } = await editing({ charts: [chart(1, 'A')] });
    await user.click(button('Change'));
    const form = screen.getByRole('dialog');
    await within(form).findByRole('img');
    server.delay = (content) => (content.type === 'over_time' && content.measurements.length === 2 ? 150 : 1);
    await user.click(checkbox('Charger'));
    await user.click(checkbox('Solar'));
    const drawn = () => JSON.parse(within(form).getByRole('img').textContent!).map((s: { name: string }) => s.name);
    await waitFor(() => expect(drawn()).toEqual(['Charger']));
    await act(() => new Promise((resolve) => setTimeout(resolve, 200)));
    expect(server.cancelled).toBe(1);
    expect(drawn()).toEqual(['Charger']);
  });

  test('when it was changed elsewhere, the work is kept and can be saved as a copy', async () => {
    const { server, user } = await editing();
    await rename(user);
    server.stored[0]!.version = 5;
    await user.click(button('Save'));
    expect(await screen.findByText(/changed somewhere else meanwhile/)).toBeTruthy();
    expect(screen.getByRole<HTMLInputElement>('textbox', { name: 'Name' }).value).toBe('Mine!');
    await user.click(button('Save as a copy'));
    await screen.findByRole('heading', { name: 'Mine! (copy)' });
    expect(server.stored.map((d) => d.name)).toEqual(['Mine', 'Mine! (copy)']);
  });

  test('without changes, cancelling and leaving just happen', async () => {
    const { user } = await editing();
    await user.click(button('Cancel'));
    await user.click(await screen.findByRole('button', { name: 'Edit' }));
    await user.click(screen.getByRole('link', { name: '‹ All dashboards' }));
    expect(await screen.findByRole('button', { name: 'New dashboard' })).toBeTruthy();
  });

  const question = () => screen.findByRole('dialog', { name: 'Leave without saving?' });

  test('cancelling with changes asks first', async () => {
    const { server, user } = await editing();
    await rename(user);
    await user.click(button('Cancel'));
    await user.click(within(await question()).getByRole('button', { name: 'Leave' }));
    await screen.findByRole('heading', { name: 'Mine' });
    expect(server.stored[0]!.name).toBe('Mine');
  });

  test('a link asks first, also one in the menu bar', async () => {
    const { user } = await editing();
    await rename(user);
    await user.click(screen.getByRole('link', { name: 'My account' }));
    await user.click(within(await question()).getByRole('button', { name: 'Keep editing' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    expect(screen.getByRole<HTMLInputElement>('textbox', { name: 'Name' }).value).toBe('Mine!');
    await user.click(screen.getByRole('link', { name: 'My account' }));
    await user.click(within(await question()).getByRole('button', { name: 'Leave' }));
    await waitFor(() => expect(window.location.pathname).toBe('/account'));
  });

  test('the Back button of the browser asks first', async () => {
    const { user } = await editing();
    await rename(user);
    act(() => window.history.back());
    const dialog = await question();
    await waitFor(() => expect(window.location.search).toBe('?id=1'));
    expect(screen.getByDisplayValue('Mine!')).toBeTruthy();
    await user.click(within(dialog).getByRole('button', { name: 'Keep editing' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    act(() => window.history.back());
    await user.click(within(await question()).getByRole('button', { name: 'Leave' }));
    expect(await screen.findByRole('button', { name: 'New dashboard' })).toBeTruthy();
    expect(window.location.search).toBe('');
  });

  test('after saving, Back goes to the previous page at once', async () => {
    const { user } = await editing();
    await rename(user);
    await user.click(button('Save'));
    await screen.findByRole('heading', { name: 'Mine!' });
    await act(() => new Promise((resolve) => setTimeout(resolve, 50)));
    act(() => window.history.back());
    expect(await screen.findByRole('button', { name: 'New dashboard' })).toBeTruthy();
  });

  test('what was chosen in the chart form counts as a change too', async () => {
    const { user } = await editing({ charts: [chart(1, 'A')] });
    await user.click(button('Change'));
    await user.click(checkbox('Charger'));
    act(() => window.history.back());
    await user.click(within(await question()).getByRole('button', { name: 'Keep editing' }));
    expect(checkbox('Charger').checked).toBe(true);
    await user.click(within(screen.getByRole('dialog', { name: 'Change chart' })).getByRole('button', { name: 'Cancel' }));
    await user.click(within(await question()).getByRole('button', { name: 'Leave' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    expect(screen.getByRole('textbox', { name: 'Name' })).toBeTruthy(); // still editing the dashboard
  });

  test('cancelling after a conflict shows what is stored now, which can be edited', async () => {
    const { server, user } = await editing();
    await rename(user);
    Object.assign(server.stored[0]!, { version: 5, name: 'Theirs' });
    await user.click(button('Save'));
    await screen.findByText(/changed somewhere else meanwhile/);
    await user.click(button('Cancel'));
    await user.click(within(await question()).getByRole('button', { name: 'Leave' }));
    await screen.findByRole('heading', { name: 'Theirs' });
    await user.click(button('Edit'));
    await rename(user);
    await user.click(button('Save'));
    await screen.findByRole('heading', { name: 'Theirs!' });
  });

  test('a menu that was open closes when leaving is confirmed', async () => {
    const { user } = await editing();
    await rename(user);
    const seen = vi.fn();
    screen.getByRole('link', { name: 'My account' }).addEventListener('click', seen);
    await user.click(screen.getByRole('link', { name: 'My account' }));
    await question();
    expect(seen).toHaveBeenCalled(); // the menu closes itself on this click
  });
});
