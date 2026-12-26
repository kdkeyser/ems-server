import { Alert, Box, Button, Checkbox, CircularProgress, FormControlLabel, MenuItem, Stack, TextField, Typography } from '@mui/material';
import { useContext, useEffect, useRef, useState } from 'react';
import { useSearchParams } from 'react-router';
import { api, ApiError, logDownload, type LogLine, type LogQuery } from '../api';
import { ErrorAlert } from '../components';
import { homeClock, homeMoment, HOME_ZONE } from '../dates';
import { language, texts } from '../i18n';
import { errorCodeOf, SessionContext } from '../session';
import { logLevels, oneOf, type ErrorCode, type LogLevel } from '../wire';

const periods = ['hour', 'day', 'week', 'month', 'custom'] as const;
type Period = (typeof periods)[number];
const HOUR = 3_600_000;
const lengths: Record<Exclude<Period, 'custom'>, number> = { hour: HOUR, day: 24 * HOUR, week: 7 * 24 * HOUR, month: 30 * 24 * HOUR };

const FOLLOW_MS = 5_000;
/** Lines are stored a little out of order, so following reads the last seconds again. In microseconds, as `at`. */
const OVERLAP = 5_000_000;
/** What following keeps on the page; the rest is a click on "Older" away. */
const MOST_FOLLOWED = 1_000;

const colors: Record<LogLevel, string> = { DEBUG: 'text.secondary', INFO: 'info.main', WARN: 'warning.main', ERROR: 'error.main' };

/** What the server logged, for admins. The choices are in the address, so that Back, reloading and bookmarks work. */
export function LogsPage() {
  const t = texts();
  const [params, setParams] = useSearchParams();
  const level = oneOf(logLevels, params.get('level')) ?? 'INFO';
  const period = oneOf(periods, params.get('period')) ?? 'day';
  const [part, search] = [params.get('part') ?? '', params.get('search') ?? ''];
  const [from, to] = [params.get('from'), params.get('to')];
  const [follow, setFollow] = useState(false);
  const [parts, setParts] = useState<string[]>([]);
  useEffect(() => { api.logParts().then(setParts, () => {}); }, []); // the log itself says what is wrong

  const choose = (changes: Record<string, string>) => setParams((old) => {
    const next = new URLSearchParams(old);
    for (const [name, value] of Object.entries(changes)) if (value) next.set(name, value); else next.delete(name);
    return next;
  }, { replace: true });
  /** The choices as a question to the server, asked now: "the last hour" moves on. */
  const query = (): LogQuery => ({
    level, part, search,
    ...(period === 'custom'
      ? { from: micros(homeMoment(from)), until: micros(homeMoment(to)) }
      : { from: micros(Date.now() - lengths[period]) }),
  });
  const following = follow && period !== 'custom';
  const { lines, more, busy, error, older, reload } = useLogs(query, [level, period, part, search, from, to].join('\n'), following);

  return (
    <Stack spacing={2} sx={{ width: 'min(1200px, calc(100vw - 32px))', ml: '50%', transform: 'translateX(-50%)' }}>
      <Typography variant="h5" component="h1">{t.logs}</Typography>
      <Stack direction="row" sx={{ flexWrap: 'wrap', gap: 1, alignItems: 'center' }}>
        <TextField select size="small" label={t.logLevel} value={level} onChange={(e) => choose({ level: e.target.value })} sx={{ minWidth: 180 }}>
          {[...logLevels].reverse().map((one) => <MenuItem key={one} value={one}>{t.logLevels[one]}</MenuItem>)}
        </TextField>
        <TextField
          select size="small" label={t.logPeriod} value={period} sx={{ minWidth: 150 }}
          onChange={(e) => choose({
            period: e.target.value,
            from: e.target.value === 'custom' ? homeClock(Date.now() - 24 * HOUR) : '', to: e.target.value === 'custom' ? homeClock(Date.now()) : '',
          })}
        >
          {periods.map((one) => <MenuItem key={one} value={one}>{t.logPeriods[one]}</MenuItem>)}
        </TextField>
        {period === 'custom' && ([['from', t.logFrom, from], ['to', t.logTo, to]] as const).map(([name, label, value]) => (
          <TextField
            key={name} type="datetime-local" size="small" label={label} value={value ?? ''} onChange={(e) => choose({ [name]: e.target.value })}
            slotProps={{ inputLabel: { shrink: true } }}
          />
        ))}
        <TextField
          select size="small" label={t.logPart} value={part} onChange={(e) => choose({ part: e.target.value })} sx={{ minWidth: 150 }}
          slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}
        >
          <MenuItem value="">{t.allParts}</MenuItem>
          {[...new Set([...parts, part])].filter(Boolean).map((one) => <MenuItem key={one} value={one}>{shortName(one)}</MenuItem>)}
        </TextField>
        <SearchField value={search} onChange={(text) => choose({ search: text })} />
        {period !== 'custom' && <FormControlLabel label={t.logFollow} control={<Checkbox checked={follow} onChange={(_, on) => setFollow(on)} />} />}
        {/* A plain link, so that the browser saves it; asked for at the moment of the click. */}
        <Button component="a" href={logDownload(query())} onClick={(e) => { e.currentTarget.setAttribute('href', logDownload(query())); }} download>{t.logDownload}</Button>
      </Stack>
      <ErrorAlert code={error} />
      {error && error !== 'logs_off' && <Button onClick={reload}>{t.tryAgain}</Button>}
      {!lines && busy && <CircularProgress sx={{ alignSelf: 'center' }} />}
      {lines?.length === 0 && !busy && !error && <Alert severity="info">{t.noLogs}</Alert>}
      {!!lines?.length && (
        <Box component="ul" aria-label={t.logs} aria-busy={busy} sx={{ m: 0, p: 0, listStyle: 'none', fontFamily: 'monospace', fontSize: 13 }}>
          {lines.map((line) => <Line key={line.at} line={line} />)}
        </Box>
      )}
      {more && <Button disabled={busy} onClick={older}>{t.logOlder}</Button>}
    </Stack>
  );
}

const micros = (at: number | undefined) => (at === undefined ? undefined : at * 1000);
/** "EnergyManager" of "io.konektis.ems.EnergyManager". */
const shortName = (part: string) => part.slice(part.lastIndexOf('.') + 1);

/** Searches when the typing stops. */
function SearchField({ value, onChange }: { value: string; onChange: (text: string) => void }) {
  const [text, setText] = useState(value);
  const latest = useRef(onChange);
  latest.current = onChange;
  useEffect(() => setText(value), [value]);
  useEffect(() => {
    if (text.trim() === value) return;
    const timer = setTimeout(() => latest.current(text.trim()), 400);
    return () => clearTimeout(timer);
  }, [text, value]);
  return (
    <TextField
      type="search" size="small" label={texts().logSearch} value={text} onChange={(e) => setText(e.target.value)}
      sx={{ flex: '1 1 160px' }} slotProps={{ htmlInput: { maxLength: 200 } }}
    />
  );
}

function Line({ line }: { line: LogLine }) {
  const [open, setOpen] = useState(false);
  const time = new Intl.DateTimeFormat(language() === 'nl' ? 'nl-BE' : 'en-GB', {
    timeZone: HOME_ZONE, day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit', second: '2-digit',
  });
  return (
    <Box component="li" sx={{ display: 'flex', flexWrap: 'wrap', columnGap: 1.5, py: 0.5, borderBottom: 1, borderColor: 'divider' }}>
      <Box component="span" sx={{ color: 'text.secondary', whiteSpace: 'nowrap' }}>{time.format(line.at / 1000)}</Box>
      <Box component="span" sx={{ color: colors[line.level], fontWeight: 700, width: 44 }}>{line.level}</Box>
      <Box component="span" title={line.part} sx={{ color: 'text.secondary' }}>{shortName(line.part)}</Box>
      <Box component="span" sx={{ flex: '1 1 300px', minWidth: 0, whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>
        {line.message}
        {line.details && <Button size="small" aria-expanded={open} onClick={() => setOpen(!open)} sx={{ py: 0, ml: 1 }}>{texts().logDetails}</Button>}
        {open && <Box component="pre" sx={{ m: 0, mt: 0.5, whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>{line.details}</Box>}
      </Box>
    </Box>
  );
}

/** The lines for the choices named by `key`, which `query` puts to the server. A new `key` starts again. */
function useLogs(query: () => LogQuery, key: string, following: boolean) {
  const session = useContext(SessionContext);
  const [shown, setShown] = useState<{ lines: LogLine[]; more: boolean }>();
  const [error, setError] = useState<ErrorCode>();
  const [busy, setBusy] = useState(true);
  const [attempt, setAttempt] = useState(0);
  /** Counts the starts, so that an answer to earlier choices is not added to the lines of later ones. */
  const start = useRef(0);
  const latest = useRef({ query, lines: shown?.lines });
  latest.current = { query, lines: shown?.lines };

  const failed = (e: unknown) => {
    if (e instanceof ApiError && e.status === 401) session?.signedOut();
    else setError(errorCodeOf(e));
  };

  useEffect(() => {
    const mine = ++start.current;
    setBusy(true);
    setError(undefined);
    api.logs(latest.current.query()).then(
      (page) => { if (mine === start.current) setShown(page); },
      (e: unknown) => { if (mine === start.current) { setShown(undefined); failed(e); } },
    ).finally(() => { if (mine === start.current) setBusy(false); });
    return () => { start.current++; };
  }, [key, attempt]);

  useEffect(() => {
    if (!following) return;
    let asking = false;
    const timer = setInterval(async () => {
      const { query: ask, lines } = latest.current;
      if (asking || !lines || document.hidden) return;
      const mine = start.current;
      asking = true;
      try {
        const all = ask();
        const page = await api.logs({ ...all, from: lines[0] ? Math.max(lines[0].at - OVERLAP, all.from ?? 0) : all.from });
        if (mine !== start.current) return;
        setError(undefined);
        // More than a page came in: what lies between isn't known, so start from here.
        setShown((old) => (page.more || !old ? page : merged(page.lines, old)));
      } catch (e) {
        if (mine === start.current) failed(e);
      } finally {
        asking = false;
      }
    }, FOLLOW_MS);
    return () => clearInterval(timer);
  }, [following]);

  const older = async () => {
    const last = shown?.lines.at(-1);
    if (!last || busy) return;
    const mine = start.current;
    setBusy(true);
    try {
      const page = await api.logs({ ...latest.current.query(), until: last.at });
      if (mine === start.current) setShown((old) => old && { lines: [...old.lines, ...page.lines], more: page.more });
    } catch (e) {
      if (mine === start.current) failed(e);
    } finally {
      if (mine === start.current) setBusy(false);
    }
  };
  return { lines: shown?.lines, more: !!shown?.more, busy, error, older: () => void older(), reload: () => setAttempt((n) => n + 1) };
}

function merged(fresh: LogLine[], old: { lines: LogLine[]; more: boolean }) {
  const known = new Set(old.lines.map((line) => line.at));
  const added = fresh.filter((line) => !known.has(line.at));
  if (!added.length) return old;
  const lines = [...added, ...old.lines].sort((a, b) => b.at - a.at);
  return lines.length > MOST_FOLLOWED ? { lines: lines.slice(0, MOST_FOLLOWED), more: true } : { lines, more: old.more };
}
