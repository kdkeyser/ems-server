import { useEffect, useState } from 'react';
import { api, ApiError } from './api';
import { useSession } from './session';
import type { ChargerChange, ChargerConnection, ChargerMode, DeviceCategory, ManagerMode, SpareLevel } from './wire';

export type ChargerControl = { mode: ChargerMode; fixedAmps: number; charging: boolean };
export type DeviceStatus = {
  name: string;
  category: DeviceCategory;
  health: { type: 'online'; lastSeenAt: number; powerW: number } | { type: 'offline'; lastSeenAt?: number | null; lastError?: string | null };
};

/** Whether there is solar power to spare for starting a machine; see docs/power-to-spare.md. */
export type Spare = { type: 'known'; watts: number; level: SpareLevel } | { type: 'unknown' };

/** The highest quarter-hour of import this month; `expectedW` only while a new one is coming. See docs/monthly-peak.md. */
export type GridPeak = { monthW: number; monthAt?: number | null; expectedW?: number | null };

/** Solar is positive while producing; everywhere else positive is consuming and negative is producing. */
export type Status = {
  devices: DeviceStatus[];
  totalSolarW: number | null;
  gridW: number | null;
  batteryW: number | null;
  batteryCharge: number | null;
  chargerW: number | null;
  heatpumpW: number | null;
  chargerConnection?: ChargerConnection | null;
  /** What is on its way: both can take a minute. */
  chargerChange?: ChargerChange | null;
  /** Missing without solar panels. */
  spare?: Spare | null;
  /** Missing when the grid meter doesn't keep it. */
  peak?: GridPeak | null;
};

/** What the server's /api/live sends; see LiveFeed.kt. */
export type LiveState = {
  status: Status | null;
  charging: ChargerControl;
  mode: ManagerMode;
  car: { soc: number; updatedAt: number } | null;
  storingHeat: boolean;
  amps: { min: number; max: number } | null;
};

/** The server repeats its state every 10 seconds, so this much silence means the connection is dead. */
const SILENCE_MS = 30_000;
const RETRY_MS = [1_000, 2_000, 4_000, 8_000, 15_000];

/** Absolute, because browsers from before 2024 don't take a relative address here. */
const liveUrl = () => `${location.origin.replace(/^http/, 'ws')}/api/live`;

/** The live state while this component is shown. `lost` stays true until a new connection delivers. */
export function useLive(): { state?: LiveState; lost: boolean } {
  const { signedOut } = useSession();
  const [state, setState] = useState<LiveState>();
  const [lost, setLost] = useState(false);

  useEffect(() => {
    let left = false;
    let attempt = 0;
    let socket: WebSocket | undefined;
    let timer: ReturnType<typeof setTimeout>;

    const disconnect = () => {
      clearTimeout(timer);
      if (socket) {
        socket.onmessage = socket.onclose = null;
        socket.close();
        socket = undefined;
      }
    };
    const connect = () => {
      socket = new WebSocket(liveUrl());
      socket.onmessage = (event) => {
        attempt = 0;
        clearTimeout(timer);
        timer = setTimeout(retry, SILENCE_MS);
        setState(JSON.parse(event.data));
        setLost(false);
      };
      socket.onclose = retry;
      timer = setTimeout(retry, SILENCE_MS);
    };
    const retry = async () => {
      disconnect();
      setLost(true);
      timer = setTimeout(connect, RETRY_MS[Math.min(attempt++, RETRY_MS.length - 1)]);
      // A browser can't see why a WebSocket was closed or refused, so ask whether the session still works.
      const ended = await api.me().then(() => false, (e) => e instanceof ApiError && e.status === 401);
      if (ended && !left) {
        disconnect();
        signedOut();
      }
    };

    connect();
    return () => {
      left = true;
      disconnect();
    };
    // `signedOut` is a new function on every render, and must not restart the connection.
  }, []);

  return { state, lost };
}
