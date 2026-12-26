import '@fontsource-variable/roboto';
import { Alert, AppBar, Button, Container, createTheme, CssBaseline, Menu, MenuItem, ThemeProvider, Toolbar, useMediaQuery } from '@mui/material';
import { useCallback, useEffect, useState, type ReactElement } from 'react';
import { BrowserRouter, Link, Navigate, Route, Routes } from 'react-router';
import { api, ApiError, type Me } from './api';
import { errorText, language, texts } from './i18n';
import { AccountPage } from './pages/AccountPage';
import { ChargerPage } from './pages/ChargerPage';
import { HomePage } from './pages/HomePage';
import { LoginPage } from './pages/LoginPage';
import { UsersPage } from './pages/UsersPage';
import { SessionContext } from './session';
import type { ErrorCode } from './wire';

const theme = createTheme({
  cssVariables: true,
  colorSchemes: { light: true, dark: true },
  typography: { fontFamily: '"Roboto Variable", sans-serif', button: { textTransform: 'none' } },
});

type State = { kind: 'loading' | 'signedOut' } | { kind: 'signedIn'; me: Me } | { kind: 'failed'; code: ErrorCode };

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

  const page = (): ReactElement | null => {
    switch (state.kind) {
      case 'loading': return null;
      case 'signedOut': return <LoginPage onSignedIn={(me) => setState({ kind: 'signedIn', me })} />;
      case 'signedIn': return <SignedIn me={state.me} signedOut={() => setState({ kind: 'signedOut' })} />;
      case 'failed': return (
        <Container maxWidth="sm" sx={{ py: 4 }}>
          <Alert severity="error" action={<Button color="inherit" onClick={() => void load()}>{texts().tryAgain}</Button>}>
            {errorText(state.code)}
          </Alert>
        </Container>
      );
    }
  };

  return (
    <ThemeProvider theme={theme}>
      <CssBaseline />
      {page()}
    </ThemeProvider>
  );
}

type SetupPage = { label: string } & ({ to: string; href?: undefined } | { href: string; to?: undefined });
const linkTo = ({ to, href }: SetupPage) => (to ? { component: Link, to } : { component: 'a', href });

function SetupMenu({ pages }: { pages: SetupPage[] }) {
  const [anchor, setAnchor] = useState<HTMLElement | null>(null);
  const close = () => setAnchor(null);
  return (
    <>
      <Button color="inherit" onClick={(e) => setAnchor(e.currentTarget)} aria-haspopup="menu">☰ {texts().menu}</Button>
      <Menu anchorEl={anchor} open={!!anchor} onClose={close}>
        {pages.map((page) => <MenuItem key={page.label} onClick={close} {...linkTo(page)}>{page.label}</MenuItem>)}
      </Menu>
    </>
  );
}

/** Page addresses here must also be listed in the server's WebApp.kt. */
function SignedIn({ me, signedOut }: { me: Me; signedOut: () => void }) {
  const t = texts();
  const managesUsers = me.permissions.includes('MANAGE_USERS');
  const managesSetup = me.permissions.includes('MANAGE_SETUP');
  const narrow = useMediaQuery('(max-width: 750px)');
  const setupPages: SetupPage[] = [
    ...(managesSetup ? [{ to: '/charger', label: t.chargerSetup }] : []),
    ...(managesUsers ? [{ to: '/users', label: t.users }] : []),
    // Not part of this app yet, so a plain link that leaves it.
    ...(managesSetup ? [{ href: '/config-ui', label: t.configuration }] : []),
  ];
  return (
    <SessionContext value={{ me, signedOut }}>
      <BrowserRouter>
        <AppBar position="static">
          <Toolbar sx={{ gap: 1 }}>
            <Button color="inherit" component={Link} to="/">⚡ {t.home}</Button>
            {!narrow && setupPages.map((page) => <Button key={page.label} color="inherit" {...linkTo(page)}>{page.label}</Button>)}
            {narrow && setupPages.length > 0 && <SetupMenu pages={setupPages} />}
            <Button color="inherit" component={Link} to="/account" sx={{ ml: 'auto' }}>{t.myAccount}</Button>
          </Toolbar>
        </AppBar>
        <Container maxWidth="sm" sx={{ py: 3 }}>
          <Routes>
            <Route path="/" element={<HomePage />} />
            {managesSetup && <Route path="/charger" element={<ChargerPage />} />}
            {managesUsers && <Route path="/users" element={<UsersPage />} />}
            <Route path="/account" element={<AccountPage />} />
            <Route path="*" element={<Navigate to="/" replace />} />
          </Routes>
        </Container>
      </BrowserRouter>
    </SessionContext>
  );
}
