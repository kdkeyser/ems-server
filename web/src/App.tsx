import '@fontsource-variable/roboto';
import { Alert, AppBar, Button, Container, createTheme, CssBaseline, ThemeProvider, Toolbar } from '@mui/material';
import { useCallback, useEffect, useState } from 'react';
import { BrowserRouter, Link, Navigate, Route, Routes } from 'react-router';
import { api, ApiError, type Me } from './api';
import { errorText, language, texts } from './i18n';
import { AccountPage } from './pages/AccountPage';
import { HomePage } from './pages/HomePage';
import { LoginPage } from './pages/LoginPage';
import { UsersPage } from './pages/UsersPage';
import { SessionContext } from './session';

const theme = createTheme({
  colorSchemes: { light: true, dark: true },
  typography: { fontFamily: '"Roboto Variable", sans-serif', button: { textTransform: 'none' } },
});

type State = { kind: 'loading' | 'signedOut' } | { kind: 'signedIn'; me: Me } | { kind: 'failed'; code: string };

export function App() {
  const [state, setState] = useState<State>({ kind: 'loading' });

  const load = useCallback(async () => {
    try {
      setState({ kind: 'signedIn', me: await api.me() });
    } catch (e) {
      if (e instanceof ApiError && e.status === 401) setState({ kind: 'signedOut' });
      else setState({ kind: 'failed', code: e instanceof ApiError ? e.code : 'unknown' });
    }
  }, []);
  useEffect(() => {
    document.documentElement.lang = language();
    void load();
  }, [load]);

  return (
    <ThemeProvider theme={theme}>
      <CssBaseline />
      {state.kind === 'failed' && (
        <Container maxWidth="sm" sx={{ py: 4 }}>
          <Alert severity="error" action={<Button color="inherit" onClick={() => void load()}>{texts().tryAgain}</Button>}>
            {errorText(state.code)}
          </Alert>
        </Container>
      )}
      {state.kind === 'signedOut' && <LoginPage onSignedIn={(me) => setState({ kind: 'signedIn', me })} />}
      {state.kind === 'signedIn' && <SignedIn me={state.me} signedOut={() => setState({ kind: 'signedOut' })} />}
    </ThemeProvider>
  );
}

/** Page addresses here must also be listed in the server's WebApp.kt. */
function SignedIn({ me, signedOut }: { me: Me; signedOut: () => void }) {
  const t = texts();
  const managesUsers = me.permissions.includes('MANAGE_USERS');
  return (
    <SessionContext value={{ me, signedOut }}>
      <BrowserRouter>
        <AppBar position="static">
          <Toolbar sx={{ gap: 1 }}>
            <Button color="inherit" component={Link} to="/">⚡ {t.home}</Button>
            {managesUsers && <Button color="inherit" component={Link} to="/users">{t.users}</Button>}
            <Button color="inherit" component={Link} to="/account" sx={{ ml: 'auto' }}>{t.myAccount}</Button>
          </Toolbar>
        </AppBar>
        <Container maxWidth="sm" sx={{ py: 3 }}>
          <Routes>
            <Route path="/" element={<HomePage />} />
            {managesUsers && <Route path="/users" element={<UsersPage />} />}
            <Route path="/account" element={<AccountPage />} />
            <Route path="*" element={<Navigate to="/" replace />} />
          </Routes>
        </Container>
      </BrowserRouter>
    </SessionContext>
  );
}
