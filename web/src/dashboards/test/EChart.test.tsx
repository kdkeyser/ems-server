import { cleanup, render } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import { EChart } from '../EChart';

const chart = vi.hoisted(() => ({ setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn(), getOption: vi.fn() }));
vi.mock('echarts/core', () => ({ use: () => {}, init: () => chart }));
afterEach(cleanup);

test('follows the size of its box and is cleaned up', () => {
  let resized = () => {};
  const disconnect = vi.fn();
  vi.stubGlobal('ResizeObserver', class { constructor(callback: () => void) { resized = callback; } observe() {} disconnect = disconnect; });
  const first = { title: {} };
  const { rerender, unmount, getByRole } = render(<EChart option={first} label="Solar" />);
  expect(getByRole('img', { name: 'Solar' })).toBeTruthy();
  resized();
  expect(chart.resize).toHaveBeenCalledTimes(1);
  const second = { title: {} };
  rerender(<EChart option={second} label="Solar" />);
  // Without notMerge, a series that was taken out would stay on the screen.
  expect(chart.setOption.mock.calls).toEqual([[first, { notMerge: true }], [second, { notMerge: true }]]);
  // What was switched off in the legend stays off when new readings come in.
  chart.getOption.mockReturnValue({ legend: [{ selected: { Solar: false } }] });
  rerender(<EChart option={{ legend: { show: true } }} label="Solar" />);
  expect(chart.setOption.mock.lastCall![0]).toEqual({ legend: { show: true, selected: { Solar: false } } });
  unmount();
  expect(chart.dispose).toHaveBeenCalledTimes(1);
  expect(disconnect).toHaveBeenCalledTimes(1);
});
