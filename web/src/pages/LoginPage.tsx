import { Button, Container, Paper, Stack, TextField, Typography } from '@mui/material';
import { useState, type FormEvent } from 'react';
import { api, type Me } from '../api';
import { ErrorAlert, PasswordField } from '../components';
import { texts } from '../i18n';
import { useAction } from '../session';

export function LoginPage({ onSignedIn }: { onSignedIn: (me: Me) => void }) {
  const t = texts();
  const { busy, error, run } = useAction();
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const submit = (e: FormEvent) => {
    e.preventDefault();
    void run(async () => onSignedIn(await api.login(username, password)));
  };
  return (
    <Container maxWidth="xs" sx={{ py: 8 }}>
      <Paper variant="outlined" sx={{ p: 3 }}>
        <form onSubmit={submit} noValidate>
          <Stack spacing={2}>
            <Typography variant="h5" component="h1">⚡ EMS</Typography>
            <TextField label={t.username} value={username} onChange={(e) => setUsername(e.target.value)}
              autoComplete="username" autoFocus required fullWidth slotProps={{ htmlInput: { autoCapitalize: 'none' } }} />
            <PasswordField label={t.password} value={password} onChange={setPassword} />
            <ErrorAlert code={error} />
            <Button type="submit" variant="contained" size="large" disabled={busy}>{t.signIn}</Button>
          </Stack>
        </form>
      </Paper>
    </Container>
  );
}
