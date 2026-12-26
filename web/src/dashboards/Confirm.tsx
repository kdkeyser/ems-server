import { Alert, Button, Dialog, DialogActions, DialogContent, DialogContentText, DialogTitle, Stack } from '@mui/material';
import { useContext, useRef, useState, type FormEvent, type ReactNode } from 'react';
import { SessionContext } from '../session';
import { failureOf, type Failure } from './api';
import { texts } from './texts';

/** Runs one request at a time, so that a double click sends it once. */
export function useRequest() {
  const session = useContext(SessionContext);
  const running = useRef(false);
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState<Failure>();
  async function run(action: () => Promise<void>) {
    if (running.current) return;
    running.current = true;
    setBusy(true);
    setFailure(undefined);
    try {
      await action();
    } catch (e) {
      const code = failureOf(e);
      if (code === 'signed_out') session?.signedOut();
      else setFailure(code);
    } finally {
      running.current = false;
      setBusy(false);
    }
  }
  return { busy, failure, run };
}

type Props = { title: string; text?: string; yes: string; no?: string; onYes: () => Promise<void>; onClose: () => void; children?: ReactNode };

/** A question that stays open, with an explanation, when carrying it out fails. */
export function Confirm({ title, text, yes, no, onYes, onClose, children }: Props) {
  const t = texts();
  const { busy, failure, run } = useRequest();
  const submit = (e: FormEvent) => {
    e.preventDefault();
    void run(onYes);
  };
  return (
    <Dialog open onClose={busy ? undefined : onClose} fullWidth maxWidth="xs">
      <form onSubmit={submit} noValidate>
        <DialogTitle sx={{ overflowWrap: 'anywhere' }}>{title}</DialogTitle>
        <DialogContent>
          <Stack spacing={2} sx={{ pt: 1 }}>
            {text && <DialogContentText>{text}</DialogContentText>}
            {children}
            {failure && <Alert severity="error">{t.failures[failure]}</Alert>}
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose} disabled={busy}>{no ?? t.cancel}</Button>
          <Button type="submit" variant="contained" disabled={busy}>{yes}</Button>
        </DialogActions>
      </form>
    </Dialog>
  );
}
