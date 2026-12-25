import { Alert, Button, Stack, Typography } from '@mui/material';
import { useState, type FormEvent } from 'react';
import { api } from '../api';
import { ErrorAlert, PasswordField } from '../components';
import { texts } from '../i18n';
import { useAction, useSession } from '../session';

export function AccountPage() {
  const t = texts();
  const { me, signedOut } = useSession();
  const change = useAction();
  const signOut = useAction();
  const [current, setCurrent] = useState('');
  const [password, setPassword] = useState('');
  const [changed, setChanged] = useState(false);
  const submit = (e: FormEvent) => {
    e.preventDefault();
    setChanged(false);
    void change.run(async () => {
      await api.changeOwnPassword(current, password);
      setCurrent('');
      setPassword('');
      setChanged(true);
    });
  };
  return (
    <Stack spacing={4} sx={{ maxWidth: 400 }}>
      <Typography variant="h5" component="h1">{me.username}</Typography>
      <form onSubmit={submit} noValidate>
        <Stack spacing={2}>
          <PasswordField label={t.currentPassword} value={current} onChange={setCurrent} />
          <PasswordField label={t.newPassword} value={password} onChange={setPassword} isNew />
          <ErrorAlert code={change.error} />
          {changed && <Alert severity="success">{t.passwordChanged}</Alert>}
          <Button type="submit" variant="contained" disabled={change.busy}>{t.changePassword}</Button>
        </Stack>
      </form>
      <Stack spacing={2}>
        <ErrorAlert code={signOut.error} />
        <Button variant="outlined" disabled={signOut.busy}
          onClick={() => void signOut.run(async () => { await api.logout(); signedOut(); })}>{t.signOut}</Button>
      </Stack>
    </Stack>
  );
}
