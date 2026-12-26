import { Alert, Box, Button, CircularProgress, Table, TableBody, TableCell, TableContainer, TableHead, TableRow, Typography, useMediaQuery } from '@mui/material';
import { useContext, useEffect, useMemo, useState } from 'react';
import { today } from '../dates';
import { SessionContext } from '../session';
import { toDate } from '../wire';
import { dashboards, failureOf, signedOut, type Failure } from './api';
import { EChart } from './EChart';
import { chartOption, formatValue, hasLighterBars, stepNamesOf, weekdayNames } from './options';
import { fit, isValid, measurementsOf, selected, titleOf, unitOf } from './rules';
import { texts } from './texts';
import type { ChartData, Content, Exact, QueryPeriod } from './types';

const REFRESH_MS = 5 * 60_000;

function showsNow(period: QueryPeriod): boolean {
  switch (period.type) {
    case 'relative': return period.range !== 'yesterday';
    case 'fixed': return period.to >= today();
    case 'exact': return toDate(period.to).getTime() > Date.now();
  }
}

type Shown = { content: Content; data: ChartData };

/** The data of a chart. What was shown stays until the new data is there; a question that is outdated by then is cancelled. */
function useChartData(content: Content, period: QueryPeriod) {
  const session = useContext(SessionContext);
  const [shown, setShown] = useState<Shown>();
  const [failure, setFailure] = useState<Failure>();
  const [busy, setBusy] = useState(true);
  const [attempt, setAttempt] = useState(0);
  const question = JSON.stringify({ content, period });

  useEffect(() => {
    const outdated = new AbortController();
    const load = async (quietly: boolean) => {
      if (!quietly) setBusy(true);
      try {
        const data = await dashboards.data(content, period, outdated.signal);
        if (outdated.signal.aborted) return;
        setShown({ content, data });
        setFailure(undefined);
      } catch (e) {
        if (outdated.signal.aborted) return;
        if (signedOut(e)) session?.signedOut();
        else if (!quietly) setFailure(failureOf(e));
      }
      setBusy(false);
    };
    if (!measurementsOf(content).length || !isValid(period)) {
      setFailure(isValid(period) ? 'no_measurements' : 'bad_period');
      setBusy(false);
      return;
    }
    void load(false);
    const timer = showsNow(period) ? setInterval(() => void load(true), REFRESH_MS) : undefined;
    return () => { outdated.abort(); clearInterval(timer); };
  }, [question, attempt]); // the question stands for the content and the period
  return { shown, failure, busy, reload: () => setAttempt((n) => n + 1) };
}

type Props = { title: string; content: Content; period: QueryPeriod; /** Called with the range someone drags across. */ onZoom?: (range: Exact) => void };

/** One chart with its title, whatever state it is in. */
export function ChartView({ title, content: chosen, period, onZoom }: Props) {
  const content = fit(chosen, period);
  const t = texts();
  const dark = useMediaQuery('(prefers-color-scheme: dark)');
  const { shown, failure, busy, reload } = useChartData(content, period);
  const option = useMemo(() => shown && chartOption(shown.content, shown.data, dark), [shown, dark]);
  const data = shown?.data;
  const zooming = onZoom && data?.type === 'over_time'
    ? { steps: data.times.length, onSelect: (first: number, last: number) => onZoom(selected(data, first, last)) } : undefined;
  const name = titleOf({ title, content });
  const empty = shown && shown.data.values.every((values) => values.every((value) => value === null));
  return (
    <Box>
      <Typography variant="subtitle1" component="h2" sx={{ overflowWrap: 'anywhere' }}>{name} ({unitOf(content)})</Typography>
      {failure && (
        <Alert severity={failure === 'no_measurements' ? 'info' : 'error'} action={retryable(failure) && <Button color="inherit" onClick={reload}>{t.tryAgain}</Button>}>
          {t.failures[failure]}
        </Alert>
      )}
      {!failure && empty && !busy && <Alert severity="info">{t.noReadings}</Alert>}
      {!failure && !shown && <Box sx={{ height: 280, display: 'grid', placeItems: 'center' }}><CircularProgress /></Box>}
      {!failure && shown && option && !empty && (
        <Box aria-busy={busy} sx={{ opacity: busy ? 0.5 : 1 }}>
          <EChart option={option} label={name} {...zooming} />
          {hasLighterBars(shown.content, shown.data) && <Typography variant="caption" component="p" color="textSecondary">{t.lighterBars}</Typography>}
          <AsTable {...shown} />
        </Box>
      )}
    </Box>
  );
}

const retryable = (failure: Failure) => failure === 'history_unavailable' || failure === 'unreachable' || failure === 'unknown';

/** The same numbers for who can't see or hover over the chart. Only made when opened, as it can be long. */
function AsTable({ content, data }: Shown) {
  const [open, setOpen] = useState(false);
  return (
    <Box component="details" onToggle={(e: React.SyntheticEvent<HTMLElement>) => setOpen((e.currentTarget as HTMLDetailsElement).open)}>
      <Typography component="summary" variant="caption" color="textSecondary" sx={{ cursor: 'pointer' }}>{texts().asTable}</Typography>
      {open && <Rows content={content} data={data} />}
    </Box>
  );
}

function Rows({ content, data }: Shown) {
  const t = texts();
  // Over time a row per step; in a heatmap a row per hour, which leaves room for the seven days.
  const heads = data.type === 'heatmap' ? weekdayNames() : measurementsOf(content).map((m) => t.measurement[m]);
  const names = data.type === 'heatmap' ? data.values[0]!.map((_, hour) => `${hour}:00`) : stepNamesOf(data).map((step) => step.long);
  return (
    <TableContainer sx={{ maxHeight: 320 }}>
      <Table size="small" stickyHeader sx={{ '& td, & th': { whiteSpace: 'nowrap' } }}>
        <TableHead><TableRow><TableCell>{data.type === 'heatmap' && t.hour}</TableCell>{heads.map((head) => <TableCell key={head} align="right">{head}</TableCell>)}</TableRow></TableHead>
        <TableBody>
          {names.map((name, row) => (
            <TableRow key={row}>
              <TableCell component="th" scope="row">{name}</TableCell>
              {heads.map((head, column) => <TableCell key={head} align="right" sx={{ fontVariantNumeric: 'tabular-nums' }}>{formatValue(content, data.values[column]?.[row])}</TableCell>)}
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </TableContainer>
  );
}
