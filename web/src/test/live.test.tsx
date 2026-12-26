import { act, renderHook } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import type { ReactNode } from 'react';
import { useLive } from '../live';
import { SessionContext } from '../session';
import { fakeServer } from './fakeServer';
import './helpers';

beforeEach(() => { vi.useFakeTimers(); });
afterEach(() => { vi.useRealTimers(); });

const pass = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms));

function start() {
  const server = fakeServer('Anna');
  const signedOut = vi.fn();
  const wrapper = ({ children }: { children: ReactNode }) => (
    <SessionContext value={{ me: { id: 2, username: 'Anna', role: 'user', permissions: [] }, signedOut }}>{children}</SessionContext>
  );
  return { server, live: server.live, signedOut, ...renderHook(() => useLive(), { wrapper }) };
}

test('shows the latest state', async () => {
  const { result, live } = start();
  expect(result.current).toEqual({ state: undefined, lost: false });
  await pass(5);
  expect(result.current).toEqual({ state: live.state, lost: false });
  live.send({ mode: 'MANUAL' });
  expect(result.current.state!.mode).toBe('MANUAL');
});

test('keeps the last state while reconnecting, and recovers', async () => {
  const { result, live } = start();
  await pass(5);
  live.drop();
  expect(result.current).toEqual({ state: live.state, lost: true });
  await pass(1_020);
  expect(result.current.lost).toBe(false);
  expect(live.connections).toBe(2);
});

test('waits longer between attempts, up to 15 seconds', async () => {
  const { live } = start();
  await pass(5);
  live.refusing = true;
  live.drop();
  for (const seconds of [1, 2, 4, 8, 15, 15]) {
    const before = live.connections;
    await pass(seconds * 1000 - 100);
    expect(live.connections, `after almost ${seconds} s`).toBe(before);
    await pass(120);
    expect(live.connections, `after ${seconds} s`).toBe(before + 1);
  }
});

test('replaces a connection that has gone silent for 30 seconds', async () => {
  const { result, live } = start();
  await pass(5);
  await pass(20_000);
  live.send();
  await pass(29_000);
  expect(result.current.lost).toBe(false);
  await pass(1_100);
  expect(result.current.lost).toBe(true);
  await pass(1_100);
  expect(result.current.lost).toBe(false);
  expect(live.connections).toBe(2);
  expect(live.open).toBe(1);
});

test('a connection that opens but never says anything is also replaced', async () => {
  const server = start();
  server.live.silent = true;
  await pass(30_020);
  expect(server.result.current.lost).toBe(true);
});

test('returns to the login page when the session has ended', async () => {
  const { server, live, signedOut } = start();
  await pass(5);
  server.session = undefined;
  live.drop();
  await pass(60_000);
  expect(signedOut).toHaveBeenCalledOnce();
  expect(live.connections).toBe(1);
});

test('stops when the page is left', async () => {
  const { live, unmount } = start();
  await pass(5);
  live.drop();
  await pass(10);
  unmount();
  await pass(60_000);
  expect(live).toMatchObject({ connections: 1, open: 0 });
});
