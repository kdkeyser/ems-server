import { Alert, Box, Button, CircularProgress, Stack, ToggleButton, ToggleButtonGroup, Typography } from '@mui/material';
import { useContext, useEffect, useState } from 'react';
import { useSearchParams } from 'react-router';
import { api, ApiError, type EnergyBar, type PowerHistory } from '../api';
import { ErrorAlert } from '../components';
import { move, periodTitle, startOf, toDay, today, type Day } from '../dates';
import { formatEnergy } from '../format';
import { texts } from '../i18n';
import { SessionContext } from '../session';
import { historyPeriods, oneOf, type ErrorCode, type HistoryPeriod } from '../wire';
import { DayCharts } from './history/DayCharts';
import { EnergyCharts } from './history/EnergyCharts';
import { color, colorVariables, houseIsPartial, total, type Source } from './history/series';

type Shown = { period: HistoryPeriod; bars: EnergyBar[]; power?: PowerHistory };

const arrow = { fontSize: '1.75rem', lineHeight: 1 };
const REFRESH_MS = 5 * 60_000;

/** The chosen period is in the address, so that Back, reloading and bookmarks work. */
export function HistoryPage() {
  const t = texts();
  const [params, setParams] = useSearchParams();
  const now = today();
  const period = oneOf(historyPeriods, params.get('period')) ?? 'day';
  const chosen = toDay(params.get('date')) ?? now;
  const day = chosen > now ? now : chosen;
  const current = startOf(period, day) === startOf(period, now);
  const show = (nextPeriod: HistoryPeriod, nextDay: Day) =>
    setParams({ period: nextPeriod, ...(nextDay < now && { date: nextDay }) });
  const { shown, error, busy, reload } = useHistory(period, startOf(period, day), current);

  return (
    <Stack spacing={2} sx={colorVariables}>
      <ToggleButtonGroup exclusive fullWidth size="small" color="primary" value={period} aria-label={t.period} onChange={(_, next: HistoryPeriod | null) => next && show(next, day)}>
        {historyPeriods.map((p) => <ToggleButton key={p} value={p}>{t.periods[p]}</ToggleButton>)}
      </ToggleButtonGroup>
      <Stack direction="row" sx={{ alignItems: 'center' }}>
        <Button aria-label={t.earlier} sx={arrow} onClick={() => show(period, move(period, day, -1))}>‹</Button>
        <Typography component="h1" variant="subtitle1" sx={{ flex: 1, textAlign: 'center' }}>{periodTitle(period, day)}</Typography>
        <Button aria-label={t.later} sx={arrow} disabled={current} onClick={() => show(period, move(period, day, 1))}>›</Button>
      </Stack>
      <ErrorAlert code={error} />
      {error && error !== 'history_off' && <Button onClick={reload}>{t.tryAgain}</Button>}
      {!shown && busy && <CircularProgress sx={{ alignSelf: 'center' }} />}
      {shown && !error && (
        // The previous period stays until the next one is there, so that the page doesn't jump.
        <Stack spacing={2} aria-busy={busy} sx={{ opacity: busy ? 0.5 : 1 }}>
          <Totals bars={shown.bars} />
          {shown.power ? <DayCharts power={shown.power} /> : <EnergyCharts period={shown.period} bars={shown.bars} />}
        </Stack>
      )}
    </Stack>
  );
}

function useHistory(period: HistoryPeriod, from: Day, current: boolean) {
  const session = useContext(SessionContext);
  const [shown, setShown] = useState<Shown>();
  const [error, setError] = useState<ErrorCode>();
  const [busy, setBusy] = useState(true);
  const [attempt, setAttempt] = useState(0);
  const reload = () => setAttempt((n) => n + 1);

  useEffect(() => {
    let outdated = false; // someone clicking quickly must not see an earlier answer arrive last
    const load = async (quietly: boolean) => {
      if (!quietly) setBusy(true);
      try {
        const [energy, power] = await Promise.all([api.energy(period, from), period === 'day' ? api.power(from) : undefined]);
        if (outdated) return;
        setShown({ period, bars: energy.bars, power });
        setError(undefined);
      } catch (e) {
        if (outdated) return;
        if (e instanceof ApiError && e.status === 401) session?.signedOut();
        else if (!quietly) setError(e instanceof ApiError ? e.code : 'unknown');
      }
      setBusy(false);
    };
    void load(false);
    const timer = current ? setInterval(() => void load(true), REFRESH_MS) : undefined;
    return () => { outdated = true; clearInterval(timer); };
  }, [period, from, current, attempt]);
  return { shown, error, busy, reload };
}

/** What the whole period adds up to. */
function Totals({ bars }: { bars: EnergyBar[] }) {
  const t = texts();
  const all: { label: string; source: Source; value: (bar: EnergyBar) => number | null; partial?: boolean }[] = [
    { label: t.solar, source: 'solar', value: (b) => b.solarWh },
    { label: t.house, source: 'house', value: (b) => b.houseWh, partial: bars.some(houseIsPartial) },
    { label: t.imported, source: 'grid', value: (b) => b.gridImportWh },
    { label: t.exported, source: 'grid', value: (b) => b.gridExportWh },
    { label: t.charger, source: 'charger', value: (b) => b.chargerWh },
    { label: t.heatPump, source: 'heatpump', value: (b) => b.heatpumpWh },
    { label: t.charged, source: 'battery', value: (b) => b.batteryChargedWh },
    { label: t.discharged, source: 'battery', value: (b) => b.batteryDischargedWh },
  ];
  const known = all.map((item) => ({ ...item, wh: total(bars, item.value) })).filter((item) => item.wh !== null);
  if (!known.length) return <Alert severity="info">{t.noHistory}</Alert>;
  return (
    <Box component="ul" aria-label={t.totals} sx={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fill, minmax(130px, 1fr))', gap: 1, m: 0, p: 0, listStyle: 'none' }}>
      {known.map(({ label, source, wh, partial }) => (
        <Box component="li" key={label} aria-label={label} sx={{ border: 1, borderColor: 'divider', borderRadius: 1, borderLeft: `4px solid ${color(source)}`, px: 1.5, py: 1 }}>
          <Typography variant="caption" component="div" color="textSecondary">{label}</Typography>
          <Typography sx={{ fontWeight: 600 }}>{partial ? t.atLeast(formatEnergy(wh!)) : formatEnergy(wh!)}</Typography>
        </Box>
      ))}
    </Box>
  );
}
