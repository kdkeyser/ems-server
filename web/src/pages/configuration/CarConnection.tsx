import { Alert, Button, Link, Typography } from '@mui/material';
import { useEffect, useState } from 'react';
import { api, type CarState } from '../../api';
import { ErrorAlert } from '../../components';
import { language, texts } from '../../i18n';
import { useAction } from '../../session';

const REFRESH_MS = 5_000;

/** How the connection to BMW is doing, including the approval it needs now and then. */
export function CarConnection() {
  const [state, setState] = useState<CarState>();
  const { error, run } = useAction();
  const retrying = useAction();
  const refresh = () => run(async () => setState(await api.carState()));
  useEffect(() => {
    void refresh();
    const timer = setInterval(() => void refresh(), REFRESH_MS);
    return () => clearInterval(timer);
  }, []);
  const retry = () => void retrying.run(async () => {
    await api.retryCar();
    setState(await api.carState());
  });
  return (
    <>
      {state && <State state={state} busy={retrying.busy} retry={retry} />}
      <ErrorAlert code={retrying.error ?? error} />
    </>
  );
}

function State({ state, busy, retry }: { state: CarState; busy: boolean; retry: () => void }) {
  const t = texts();
  switch (state.type) {
    case 'off': return <Typography color="textSecondary">{t.carOff}</Typography>;
    case 'connecting': return <Typography color="textSecondary">{t.carConnecting}</Typography>;
    case 'connected': return <Typography color="success">{t.carConnected}</Typography>;
    case 'retrying': return <Alert severity="warning">{t.carRetrying}</Alert>;
    case 'approval_needed': {
      const until = new Date(state.expiresAt).toLocaleTimeString(language(), { hour: '2-digit', minute: '2-digit' });
      return (
        <Alert severity="warning">
          <Typography variant="body2">{t.carApproval(until)}</Typography>
          {state.url
            ? <Link href={state.url} target="_blank" rel="noopener noreferrer" sx={{ overflowWrap: 'anywhere' }}>{state.url}</Link>
            : <Typography variant="body2">{t.carNoAddress}</Typography>}
          <Typography variant="h6" component="p">{state.code}</Typography>
        </Alert>
      );
    }
    case 'failed':
      return (
        <Alert severity="error" action={<Button color="inherit" size="small" disabled={busy} onClick={retry}>{t.tryAgain}</Button>}>
          {t.carFailures[state.reason]}
        </Alert>
      );
  }
}
