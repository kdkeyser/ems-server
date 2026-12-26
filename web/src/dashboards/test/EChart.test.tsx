import { cleanup, fireEvent, render } from '@testing-library/react';
import { afterEach, describe, expect, test, vi } from 'vitest';
import { EChart } from '../EChart';

const chart = vi.hoisted(() => ({ setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn(), getOption: vi.fn(), convertFromPixel: vi.fn(), convertToPixel: vi.fn(), containPixel: vi.fn() }));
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

describe('selecting a range by dragging', () => {
  /** A plot from 40 to 140 px with 10 steps of 10 px; the legend is above 20 px. */
  function draw() {
    vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
    chart.containPixel.mockImplementation((_: unknown, [x, y]: number[]) => x! >= 40 && x! <= 140 && y! > 20);
    chart.convertFromPixel.mockImplementation((_: unknown, x: number) => Math.floor((x - 40) / 10));
    chart.convertToPixel.mockImplementation((_: unknown, step: number) => 45 + 10 * step);
    const onSelect = vi.fn();
    const { getByRole, queryByTestId } = render(<EChart option={{ xAxis: { boundaryGap: true } }} label="Solar" steps={10} onSelect={onSelect} />);
    const at = (x: number, y = 100) => ({ clientX: x, clientY: y, pointerId: 1, isPrimary: true, button: 0 });
    const box = getByRole('img');
    return { box, at, onSelect, shade: () => queryByTestId('selection') };
  }

  test('works in both directions, and stops at the edges of the chart', () => {
    const { box, at, onSelect, shade } = draw();
    fireEvent.pointerDown(box, at(61));
    fireEvent.pointerMove(box, at(95));
    expect(shade()!.style).toMatchObject({ left: '60px', width: '40px' }); // bars 2 to 5, whole
    fireEvent.pointerUp(box, at(95));
    expect(shade()).toBeNull();
    fireEvent.pointerDown(box, at(75));
    fireEvent.pointerMove(box, at(5));
    fireEvent.pointerUp(box, at(5));
    fireEvent.pointerDown(box, at(75));
    fireEvent.pointerMove(box, at(500));
    fireEvent.pointerUp(box, at(500));
    expect(onSelect.mock.calls).toEqual([[2, 5], [0, 3], [3, 9]]);
  });

  test('a click, the legend, or scrolling the page with a finger select nothing', () => {
    const { box, at, onSelect, shade } = draw();
    fireEvent.pointerDown(box, at(61));
    fireEvent.pointerMove(box, at(64));
    fireEvent.pointerUp(box, at(64));
    fireEvent.pointerDown(box, at(61, 10));
    fireEvent.pointerMove(box, at(95, 10));
    fireEvent.pointerUp(box, at(95, 10));
    fireEvent.pointerDown(box, at(61));
    fireEvent.pointerMove(box, at(95));
    fireEvent.pointerCancel(box, at(95)); // what a browser sends when it takes over to scroll
    fireEvent.pointerUp(box, at(95));
    expect(onSelect).not.toHaveBeenCalled();
    expect(shade()).toBeNull();
  });
});
