import { Alert, Button, Card, CircularProgress, List, ListItem, ListItemButton, ListItemText, Stack, TextField, Typography } from '@mui/material';
import { useContext, useEffect, useState } from 'react';
import { Link, useLocation, useNavigate, useSearchParams } from 'react-router';
import { SessionContext } from '../session';
import { dashboards, failureOf, type Failure } from './api';
import { Confirm } from './Confirm';
import { DashboardView } from './DashboardView';
import { texts } from './texts';
import type { Summary } from './types';

/** Dashboards people build themselves. The rest of the app only knows this page; see docs/dashboards.md. */
export default function DashboardsPage() {
  const [params] = useSearchParams();
  const location = useLocation();
  const id = Number(params.get('id') ?? undefined);
  const open = Number.isInteger(id);
  return (
    // Charts next to each other need more room than the narrow column of the other pages.
    <Stack spacing={2} sx={open ? { width: 'min(1200px, calc(100vw - 32px))', ml: '50%', transform: 'translateX(-50%)' } : undefined}>
      {open && <Button component={Link} to="/dashboards" sx={{ alignSelf: 'start' }}>‹ {texts().back}</Button>}
      {open ? <DashboardView key={id} id={id} startEditing={location.state?.edit === true} /> : <Overview />}
    </Stack>
  );
}

function Overview() {
  const t = texts();
  const session = useContext(SessionContext);
  const navigate = useNavigate();
  const [list, setList] = useState<Summary[]>();
  const [failure, setFailure] = useState<Failure>();
  const [name, setName] = useState<string>();
  useEffect(() => {
    dashboards.list().then(setList, (e: unknown) => {
      if (failureOf(e) === 'signed_out') session?.signedOut();
      else setFailure(failureOf(e));
    });
  }, []);
  const create = async () => {
    const made = await dashboards.add({ name: name ?? '', shared: false, period: { type: 'relative', range: 'last_7_days' }, charts: [] });
    void navigate(`/dashboards?id=${made.id}`, { state: { edit: true } });
  };
  return (
    <>
      <Typography variant="h5" component="h1">{t.dashboards}</Typography>
      <Typography color="textSecondary">{t.intro}</Typography>
      {failure && <Alert severity="error">{t.failures[failure]}</Alert>}
      {!list && !failure && <CircularProgress sx={{ alignSelf: 'center' }} />}
      {list?.length === 0 && <Alert severity="info">{t.none}</Alert>}
      {!!list?.length && (
        <Card variant="outlined">
          <List disablePadding>
            {list.map((item) => (
              <ListItem key={item.id} disablePadding>
                <ListItemButton component={Link} to={`/dashboards?id=${item.id}`}>
                  <ListItemText primary={item.name} secondary={item.mine ? item.shared && t.sharedByMe : t.sharedBy(item.owner)} sx={{ overflowWrap: 'anywhere' }} />
                </ListItemButton>
              </ListItem>
            ))}
          </List>
        </Card>
      )}
      <Button variant="contained" sx={{ alignSelf: 'start' }} onClick={() => setName('')}>{t.newDashboard}</Button>
      {name !== undefined && (
        <Confirm title={t.newDashboard} yes={t.create} onYes={create} onClose={() => setName(undefined)}>
          <TextField autoFocus label={t.name} value={name} onChange={(e) => setName(e.target.value)} slotProps={{ htmlInput: { maxLength: 80 } }} />
        </Confirm>
      )}
    </>
  );
}
