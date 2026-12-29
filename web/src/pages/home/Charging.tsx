import { Box, Button, Card, CardContent, CircularProgress, Slider, Stack, ToggleButton, ToggleButtonGroup, Typography } from '@mui/material';
import { useEffect, useRef, useState } from 'react';
import { api } from '../../api';
import { ErrorAlert } from '../../components';
import { ageText, formatWatts } from '../../format';
import { texts } from '../../i18n';
import type { ChargerControl, LiveState } from '../../live';
import { useAction } from '../../session';
import type { ChargerMode } from '../../wire';

/** The control loop runs every few seconds; after this long the button stops waiting for it. */
const CONFIRM_MS = 30_000;

type Props = { live: LiveState; amps: { min: number; max: number }; disabled: boolean };

/** Everyday charging, for every user. */
export function Charging({ live, amps: range, disabled }: Props) {
  const t = texts();
  const { error, send } = useSendCharging(() => { setDraft({}); setPending(undefined); });
  const control = live.charging;

  // What this user chose but the EMS doesn't know yet: a choice before starting, or a slider on its way.
  const [draft, setDraft] = useState<{ mode?: ChargerMode; amps?: number }>({});
  const dragging = useRef(false);
  useEffect(() => {
    setDraft((old) => (dragging.current ? { amps: old.amps } : {}));
  }, [control.mode, control.fixedAmps, control.charging]);

  const [pending, setPending] = useState<'starting' | 'stopping'>();
  useEffect(() => {
    setPending(undefined);
  }, [control.charging]);
  useEffect(() => {
    if (!pending) return;
    const timer = setTimeout(() => setPending(undefined), CONFIRM_MS);
    return () => clearTimeout(timer);
  }, [pending]);

  // Nothing else can change while a start or stop is on its way: a running session follows changes at
  // once, which would undo the stop.
  const waiting = disabled || !!pending;
  const connection = live.status?.chargerConnection;
  const available = (!!connection && connection !== 'Unknown') || (live.status?.chargerW ?? null) !== null;
  const locked = waiting || !available;
  const solarAllowed = live.mode === 'AUTO';
  const mode = solarAllowed ? draft.mode ?? control.mode : 'FIXED';
  // A current stored earlier may be outside the range.
  const amps = Math.min(range.max, Math.max(range.min, draft.amps ?? control.fixedAmps));

  // A slider that is disabled or removed during a drag never reports the end of it.
  useEffect(() => {
    if (!dragging.current) return;
    dragging.current = false;
    setDraft((old) => ({ mode: old.mode }));
  }, [locked, mode]);

  const change = (next: { mode?: ChargerMode; amps?: number }) => {
    setDraft((old) => ({ ...old, ...next }));
    // A running session follows at once; otherwise the choice is used when starting.
    if (control.charging) send({ mode: next.mode ?? mode, fixedAmps: next.amps ?? amps, charging: true });
  };
  const toggle = () => {
    setPending(control.charging ? 'stopping' : 'starting');
    // Stopping keeps the stored mode, so stopping in manual mode doesn't forget "solar".
    send({ mode: control.charging ? control.mode : mode, fixedAmps: amps, charging: !control.charging });
  };

  return (
    <Card variant="outlined" component="section" aria-label={t.charging}>
      <CardContent>
        <Stack spacing={2}>
          <Box>
            <Typography variant="h6" component="h2">{t.charging}</Typography>
            <Typography>{carStatus(live)}</Typography>
            {live.car && <CarBattery {...live.car} />}
          </Box>
          {connection !== 'NotConnected' && (
            <>
              <ToggleButtonGroup exclusive fullWidth color="primary" value={mode} disabled={locked} aria-label={t.chargingMode}
                onChange={(_, value: ChargerMode | null) => value && change({ mode: value })}>
                <ToggleButton value="SOLAR" disabled={locked || !solarAllowed}>{t.solarSurplus}</ToggleButton>
                <ToggleButton value="FIXED">{t.fixedPower}</ToggleButton>
              </ToggleButtonGroup>
              {!solarAllowed && <Typography variant="body2" color="textSecondary">{t.manualChargingNote}</Typography>}
              {mode === 'FIXED' && (
                <Box>
                  <Stack direction="row" sx={{ justifyContent: 'space-between' }}>
                    <Typography id="fixed-current">{t.fixedCurrent}</Typography>
                    <Typography sx={{ fontWeight: 600 }}>{amps} A</Typography>
                  </Stack>
                  <Box sx={{ px: 1.5 }}>
                    <Slider
                      aria-labelledby="fixed-current" value={amps} min={range.min} max={range.max} disabled={locked}
                      marks={[range.min, range.max].map((value) => ({ value, label: `${value} A` }))}
                      onChange={(_, value) => { dragging.current = true; setDraft((old) => ({ ...old, amps: value as number })); }}
                      onChangeCommitted={(_, value) => { dragging.current = false; change({ amps: value as number }); }}
                    />
                  </Box>
                </Box>
              )}
              <ErrorAlert code={error} />
              <Button
                size="large" variant="contained" onClick={toggle}
                // Stopping is always possible: the server remembers it for when the charger is back.
                disabled={waiting || (!available && !control.charging)}
                color={control.charging ? 'error' : 'primary'}
                startIcon={pending && <CircularProgress size={18} color="inherit" aria-hidden />}
              >
                {pending ? t[pending] : control.charging ? t.stopCharging : t.startCharging}
              </Button>
            </>
          )}
        </Stack>
      </CardContent>
    </Card>
  );
}

/** Sends one change at a time. When several are made meanwhile, only the last one matters. */
function useSendCharging(onFailed: () => void) {
  const { error, run } = useAction();
  const next = useRef<ChargerControl>(undefined);
  const send = (control: ChargerControl) => {
    next.current = control;
    void run(async () => {
      try {
        while (next.current) {
          const sending = next.current;
          next.current = undefined;
          await api.setCharging(sending);
        }
      } catch (e) {
        next.current = undefined;
        onFailed();
        throw e;
      }
    });
  };
  return { error, send };
}

function carStatus({ status, charging }: LiveState): string {
  const t = texts();
  const watts = status?.chargerW ?? null;
  switch (status?.chargerChange) {
    case 'starting': return t.chargingStarts;
    case 'stopping': return t.chargingStops;
    case null: case undefined: break;
  }
  switch (status?.chargerConnection) {
    case 'NotConnected': return t.noCar;
    case 'Charging':
      if (watts !== 0) return watts === null ? t.charging : `${t.charging} — ${formatWatts(watts)}`;
    // The session goes on, but the car takes nothing.
    // falls through
    case 'Connected': return charging.charging ? t.carNotDrawing : t.connectedIdle;
    case 'Unknown': case null: case undefined:
      return watts === null ? t.chargerStatusUnavailable : `${t.chargerOnline} — ${formatWatts(watts)}`;
  }
}

function CarBattery({ soc, updatedAt }: { soc: number; updatedAt: number }) {
  // The live feed repeats itself every 10 seconds, which also keeps this age up to date.
  const age = ageText(updatedAt, Date.now());
  return <Typography color="textSecondary">{texts().carBattery(soc)}{age && ` (${age})`}</Typography>;
}
