import { act } from '@testing-library/react';
import { vi } from 'vitest';
import type { DeviceStatus, LiveState } from '../live';
import type { DeviceCategory } from '../wire';

export const online = (name: string, category: DeviceCategory, powerW = 0): DeviceStatus => ({ name, category, health: { type: 'online', lastSeenAt: 0, powerW } });
export const offline = (name: string, category: DeviceCategory): DeviceStatus => ({ name, category, health: { type: 'offline', lastError: 'timed out' } });

const start: LiveState = {
  status: {
    devices: [online('Grid meter', 'grid'), online('Roof', 'solar'), online('battery', 'battery'), online('charger', 'charger'), online('heatpump', 'heatpump')],
    totalSolarW: 3200, gridW: -950, batteryW: 1400, batteryCharge: 64, chargerW: 0, heatpumpW: 350, chargerConnection: 'Connected',
  },
  charging: { mode: 'SOLAR', fixedAmps: 16, charging: false },
  mode: 'AUTO',
  car: null,
  storingHeat: false,
  amps: { min: 6, max: 32 },
};

/** Stands in for the server's /api/live: sends the whole state on connecting and whenever a test changes it. */
export function fakeLive() {
  const live = {
    state: start,
    connections: 0,
    open: 0,
    /** New connections are refused. */
    refusing: false,
    /** Connections open, but nothing ever arrives. */
    silent: false,
    send(change: Partial<LiveState> = {}) {
      live.state = { ...live.state, ...change };
      act(() => { socket?.onmessage?.({ data: JSON.stringify(live.state) }); });
    },
    status(change: Partial<NonNullable<LiveState['status']>>) {
      live.send({ status: { ...live.state.status!, ...change } });
    },
    drop() {
      const dropped = socket;
      act(() => { dropped?.close(); dropped?.onclose?.(); });
    },
  };
  let socket: FakeSocket | undefined;

  class FakeSocket {
    onmessage?: (event: { data: string }) => void;
    onclose?: () => void;
    private closed = false;
    constructor(readonly url: string) {
      if (url !== `ws://${location.host}/api/live`) throw new Error(`Unexpected address ${url}`);
      live.connections++;
      live.open++;
      socket = this;
      setTimeout(() => {
        if (this.closed) return;
        if (live.refusing) live.drop();
        else if (!live.silent) live.send();
      }, 5);
    }
    close() {
      if (!this.closed) live.open--;
      this.closed = true;
      if (socket === this) socket = undefined;
    }
  }
  vi.stubGlobal('WebSocket', FakeSocket);
  return live;
}
