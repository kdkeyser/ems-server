import { Card, CardActionArea, CardContent, Stack, Typography } from '@mui/material';
import { texts } from '../i18n';
import { useSession } from '../session';

/** Links to the pages that have not moved into this app yet. */
export function HomePage() {
  const t = texts();
  const { me } = useSession();
  const pages = [
    { href: '/status', title: t.status, text: t.statusText },
    { href: '/ocpp-ui', title: t.charger, text: t.chargerText },
    ...(me.permissions.includes('MANAGE_SETUP') ? [{ href: '/config-ui', title: t.configuration, text: t.configurationText }] : []),
  ];
  return (
    <Stack spacing={2}>
      {pages.map((page) => (
        <Card key={page.href} variant="outlined">
          <CardActionArea href={page.href}>
            <CardContent>
              <Typography variant="h6" component="h2">{page.title}</Typography>
              <Typography color="textSecondary">{page.text}</Typography>
            </CardContent>
          </CardActionArea>
        </Card>
      ))}
    </Stack>
  );
}
