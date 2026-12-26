import { Alert, Button, Chip, CircularProgress, List, ListItem, ListItemText, Paper, Stack, Table, TableBody, TableCell, TableContainer, TableHead, TableRow, TextField, Typography } from '@mui/material';
import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react';
import { Link } from 'react-router';
import { api, type Charger, type ChargingSession } from '../api';
import { ErrorAlert, FormDialog } from '../components';
import { formatEnergy, formatWatts } from '../format';
import { language, texts } from '../i18n';
import { useAction } from '../session';

const REFRESH_MS = 10_000;

type Data = { chargers: Charger[]; idTags: string[]; acceptsUnknown: boolean; sessions: ChargingSession[] };
type Confirmation = { title: string; text: string; submitLabel: string; danger?: boolean; action: () => Promise<void> };

/** Setting up chargers and charge cards, for admins. Everything a charger reports is shown as plain text only. */
export function ChargerPage() {
  const t = texts();
  const { data, error, refresh } = useSetup();
  const accepting = useAction();
  const [confirmation, setConfirmation] = useState<Confirmation>();

  const accept = (id: string) => void accepting.run(async () => {
    await api.setChargerAccepted(id, true);
    refresh();
  });

  return (
    <Stack spacing={3}>
      <ErrorAlert code={error} />
      <Stack component="section" spacing={1}>
        <Typography variant="h5" component="h1">{t.chargers}</Typography>
        <ErrorAlert code={accepting.error} />
        {!data && !error && <CircularProgress sx={{ alignSelf: 'center' }} />}
        {data?.chargers.length === 0 && <Alert severity="info">{t.noChargers}</Alert>}
        {!!data?.chargers.length && (
          <Paper variant="outlined">
            <List disablePadding>
              {data.chargers.map((charger) => (
                <ListItem key={charger.id} divider sx={{ flexDirection: 'column', alignItems: 'stretch', gap: 1 }}>
                  <Stack direction="row" spacing={1} sx={{ alignItems: 'center', flexWrap: 'wrap' }}>
                    <Typography sx={{ fontWeight: 600, overflowWrap: 'anywhere' }}>{charger.id}</Typography>
                    <Chip size="small" label={charger.online ? t.online : t.offline} color={charger.online ? 'success' : 'default'} />
                    {!charger.accepted && <Chip size="small" label={t.notAccepted} color="warning" />}
                  </Stack>
                  <Details charger={charger} />
                  <Stack direction="row" spacing={1} sx={{ flexWrap: 'wrap' }}>
                    {charger.accepted
                      ? <Button size="small" color="error" onClick={() => setConfirmation({
                          title: t.revokeTitle(charger.id), text: t.revokeText, submitLabel: t.revoke, danger: true,
                          action: () => api.setChargerAccepted(charger.id, false),
                        })}>{t.revoke}</Button>
                      : <Button size="small" variant="contained" disabled={accepting.busy} onClick={() => accept(charger.id)}>{t.accept}</Button>}
                    <Button size="small" onClick={() => setConfirmation({
                      title: t.resetTitle(charger.id), text: t.resetText, submitLabel: t.reset, action: () => api.resetCharger(charger.id),
                    })}>{t.reset}</Button>
                    <Button size="small" onClick={() => setConfirmation({
                      title: t.clearLimitsTitle(charger.id), text: t.clearLimitsText, submitLabel: t.clearLimits, action: () => api.clearChargerLimits(charger.id),
                    })}>{t.clearLimits}</Button>
                  </Stack>
                </ListItem>
              ))}
            </List>
          </Paper>
        )}
      </Stack>

      <Stack component="section" spacing={1}>
        <Typography variant="h5" component="h2">{t.chargeCards}</Typography>
        {data && (data.acceptsUnknown
          ? <Alert severity="info" action={<Button color="inherit" size="small" component={Link} to="/configuration">{t.configuration}</Button>}>{t.anyCardText}</Alert>
          : <Typography color="textSecondary">{t.chargeCardsText}</Typography>)}
        <AddIdTag onDone={refresh} />
        {data?.idTags.length === 0 && <Typography color="textSecondary">{t.noChargeCards}</Typography>}
        {!!data?.idTags.length && (
          <Paper variant="outlined">
            <List disablePadding>
              {data.idTags.map((idTag) => (
                <ListItem key={idTag} divider sx={{ gap: 1 }}>
                  <ListItemText primary={idTag} sx={{ overflowWrap: 'anywhere' }} />
                  <Button size="small" color="error" onClick={() => setConfirmation({
                    title: t.removeTitle(idTag), text: data.acceptsUnknown ? t.removeAnyCardText : t.removeCardText, submitLabel: t.remove, danger: true, action: () => api.removeIdTag(idTag),
                  })}>{t.remove}</Button>
                </ListItem>
              ))}
            </List>
          </Paper>
        )}
      </Stack>

      <Stack component="section" spacing={1}>
        <Typography variant="h5" component="h2">{t.sessions}</Typography>
        {data?.sessions.length === 0 && <Typography color="textSecondary">{t.noSessions}</Typography>}
        {!!data?.sessions.length && <Sessions sessions={data.sessions} />}
      </Stack>

      {confirmation && (
        <FormDialog {...confirmation} onClose={() => setConfirmation(undefined)}
          onSubmit={async () => { await confirmation.action(); refresh(); }} />
      )}
    </Stack>
  );
}

/** Loads the page's data now, every 10 seconds, and on [refresh]. A failure keeps what was shown. */
function useSetup() {
  const { error, run } = useAction();
  const [data, setData] = useState<Data>();
  const again = useRef(false);
  const latest = useRef(run);
  latest.current = run;

  const refresh = useCallback(() => {
    // A load that was already on its way may predate the change that asks for this one.
    again.current = true;
    void latest.current(async () => {
      while (again.current) {
        again.current = false;
        const [chargers, { idTags, acceptsUnknown }, sessions] = await Promise.all([api.chargers(), api.idTags(), api.sessions()]);
        setData({ chargers, idTags, acceptsUnknown, sessions });
      }
    });
  }, []);
  useEffect(() => {
    refresh();
    const timer = setInterval(refresh, REFRESH_MS);
    return () => clearInterval(timer);
  }, [refresh]);
  return { data, error, refresh };
}

function Details({ charger }: { charger: Charger }) {
  const t = texts();
  const lines = [
    [charger.vendor, charger.model].filter(Boolean).join(' '),
    ...charger.connectors.map((c) => `${t.connector} ${c.connectorId}: ${c.status ?? t.chargerStatusUnavailable}${c.powerW === null ? '' : `, ${formatWatts(c.powerW)}`}`),
    charger.smartChargingSupported ? '' : t.noCurrentLimit,
    charger.powerReadable ? '' : t.noPowerReading,
  ].filter(Boolean);
  return <div>{lines.map((line, i) => <Typography key={i} variant="body2" color="textSecondary" sx={{ overflowWrap: 'anywhere' }}>{line}</Typography>)}</div>;
}

function AddIdTag({ onDone }: { onDone: () => void }) {
  const t = texts();
  const { busy, error, run } = useAction();
  const [idTag, setIdTag] = useState('');
  const submit = (e: FormEvent) => {
    e.preventDefault();
    const value = idTag.trim();
    if (!value) return;
    void run(async () => {
      await api.addIdTag(value);
      setIdTag('');
      onDone();
    });
  };
  return (
    <form onSubmit={submit}>
      <Stack spacing={1}>
        <Stack direction="row" spacing={1}>
          <TextField label="idTag" value={idTag} onChange={(e) => setIdTag(e.target.value)} size="small" fullWidth autoComplete="off" slotProps={{ htmlInput: { maxLength: 20 } }} />
          <Button type="submit" variant="contained" disabled={busy || !idTag.trim()}>{t.add}</Button>
        </Stack>
        <ErrorAlert code={error} />
      </Stack>
    </form>
  );
}

function Sessions({ sessions }: { sessions: ChargingSession[] }) {
  const t = texts();
  const started = new Intl.DateTimeFormat(language() === 'nl' ? 'nl-BE' : 'en-GB', { dateStyle: 'medium', timeStyle: 'short' });
  return (
    <TableContainer component={Paper} variant="outlined">
      <Table size="small">
        <TableHead>
          <TableRow>
            <TableCell>{t.started}</TableCell>
            <TableCell align="right">{t.energy}</TableCell>
            <TableCell>idTag</TableCell>
          </TableRow>
        </TableHead>
        <TableBody>
          {sessions.map((s) => (
            <TableRow key={`${s.chargerId} ${s.id}`}>
              <TableCell>{started.format(s.startedAt)}</TableCell>
              <TableCell align="right">{s.stoppedAt === null ? t.running : s.energyWh === null ? '–' : formatEnergy(s.energyWh)}</TableCell>
              <TableCell sx={{ overflowWrap: 'anywhere' }}>{s.idTag ?? '—'}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </TableContainer>
  );
}
