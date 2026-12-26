import '@fontsource-variable/roboto';
import { Alert, AppBar, Button, Container, createTheme, CssBaseline, Menu, MenuItem, ThemeProvider, Toolbar, useMediaQuery } from '@mui/material';
import { lazy, Suspense, useCallback, useEffect, useState, type ReactElement } from 'react';
import { BrowserRouter, Link, Navigate, Route, Routes } from 'react-router';
import { api, ApiError, type Me } from './api';
import { errorText, language, texts } from './i18n';
import { AccountPage } from './pages/AccountPage';
import { ChargerPage } from './pages/ChargerPage';
import { ConfigurationPage } from './pages/ConfigurationPage';
import { HistoryPage } from './pages/HistoryPage';
import { HomePage } from './pages/HomePage';
import { LoginPage } from './pages/LoginPage';
import { LogsPage } from './pages/LogsPage';
import { UsersPage } from './pages/UsersPage';
import { SessionContext } from './session';
import type { ErrorCode } from './wire';

/** Only loaded when opened, as its chart library is large. Can be removed: see docs/dashboards.md. */
const DashboardsPage = lazy(() => import('./dashboards/DashboardsPage').catch(() => ({
  default: () => <Alert severity="error">{errorText('unreachable')}</Alert>,
})));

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

type Page = { to: string; label: string };

function PagesMenu({ pages }: { pages: Page[] }) {
  const [anchor, setAnchor] = useState<HTMLElement | null>(null);
  const close = () => setAnchor(null);
  return (
    <>
      <Button color="inherit" onClick={(e) => setAnchor(e.currentTarget)} aria-haspopup="menu">☰ {texts().menu}</Button>
      <Menu anchorEl={anchor} open={!!anchor} onClose={close}>
        {pages.map((page) => <MenuItem key={page.to} onClick={close} component={Link} to={page.to}>{page.label}</MenuItem>)}
      </Menu>
    </>
  );
}

/** Page addresses here must also be listed in the server's WebApp.kt. */
function SignedIn({ me, signedOut }: { me: Me; signedOut: () => void }) {
  const t = texts();
  const managesUsers = me.permissions.includes('MANAGE_USERS');
  const managesSetup = me.permissions.includes('MANAGE_SETUP');
  const viewsLogs = me.permissions.includes('VIEW_LOGS');
  const narrow = useMediaQuery('(max-width: 960px)');
  const pages: Page[] = [
    { to: '/energy', label: t.history },
    { to: '/dashboards', label: 'Dashboards' },
    ...(managesSetup ? [{ to: '/charger', label: t.chargerSetup }] : []),
    ...(managesUsers ? [{ to: '/users', label: t.users }] : []),
    ...(managesSetup ? [{ to: '/configuration', label: t.configuration }] : []),
    ...(viewsLogs ? [{ to: '/logs', label: t.logs }] : []),
  ];
  const inMenu = narrow && pages.length > 1;
  return (
    <SessionContext value={{ me, signedOut }}>
      <BrowserRouter>
        <AppBar position="static">
          <Toolbar sx={{ gap: 1 }}>
            <Button color="inherit" component={Link} to="/">⚡ {t.home}</Button>
            {!inMenu && pages.map((page) => <Button key={page.to} color="inherit" component={Link} to={page.to}>{page.label}</Button>)}
            {inMenu && <PagesMenu pages={pages} />}
            <Button color="inherit" component={Link} to="/account" sx={{ ml: 'auto' }}>{t.myAccount}</Button>
          </Toolbar>
        </AppBar>
        <Container maxWidth="sm" sx={{ py: 3 }}>
          <Routes>
            <Route path="/" element={<HomePage />} />
            <Route path="/energy" element={<HistoryPage />} />
            <Route path="/dashboards" element={<Suspense><DashboardsPage /></Suspense>} />
            {managesSetup && <Route path="/charger" element={<ChargerPage />} />}
            {managesSetup && <Route path="/configuration" element={<ConfigurationPage />} />}
            {managesUsers && <Route path="/users" element={<UsersPage />} />}
            {viewsLogs && <Route path="/logs" element={<LogsPage />} />}
            <Route path="/account" element={<AccountPage />} />
            <Route path="*" element={<Navigate to="/" replace />} />
          </Routes>
        </Container>
      </BrowserRouter>
    </SessionContext>
  );
}
