import { Card, CardContent, Stack, ToggleButton, ToggleButtonGroup, Typography } from '@mui/material';
import { useState } from 'react';
import { api } from '../../api';
import { ErrorAlert, FormDialog } from '../../components';
import { texts } from '../../i18n';
import type { ManagerMode } from '../../live';
import { useAction, useSession } from '../../session';

export function ModeCard({ mode, disabled }: { mode: ManagerMode; disabled: boolean }) {
  const t = texts();
  const mayChange = useSession().me.permissions.includes('CHANGE_MODE');
  const { busy, error, run } = useAction();
  const [confirming, setConfirming] = useState(false);
  return (
    <Card variant="outlined" component="section" aria-label={t.emsMode}>
      <CardContent>
        <Stack spacing={1.5}>
          <Typography variant="h6" component="h2">{t.emsMode}</Typography>
          <ToggleButtonGroup exclusive fullWidth color="primary" value={mode} disabled={disabled || busy || !mayChange} aria-label={t.emsMode}
            onChange={(_, value: ManagerMode | null) => {
              if (value === 'MANUAL') setConfirming(true);
              if (value === 'AUTO') void run(() => api.setMode('AUTO'));
            }}>
            <ToggleButton value="AUTO">{t.automatic}</ToggleButton>
            <ToggleButton value="MANUAL">{t.manual}</ToggleButton>
          </ToggleButtonGroup>
          <Typography variant="body2" color="textSecondary">{mode === 'AUTO' ? t.automaticText : t.manualText}</Typography>
          {!mayChange && <Typography variant="body2" color="textSecondary">{t.adminOnly}</Typography>}
          <ErrorAlert code={error} />
        </Stack>
      </CardContent>
      {confirming && (
        <FormDialog title={t.manualTitle} text={t.manualWarning} submitLabel={t.manualConfirm}
          onSubmit={() => api.setMode('MANUAL')} onClose={() => setConfirming(false)} />
      )}
    </Card>
  );
}
