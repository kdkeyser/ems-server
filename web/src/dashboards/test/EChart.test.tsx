import { cleanup, render } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import { EChart } from '../EChart';

const chart = vi.hoisted(() => ({ setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn() }));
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
  unmount();
  expect(chart.dispose).toHaveBeenCalledTimes(1);
  expect(disconnect).toHaveBeenCalledTimes(1);
});
