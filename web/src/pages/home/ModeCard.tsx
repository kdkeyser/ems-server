import { Card, CardContent, Stack, ToggleButton, ToggleButtonGroup, Typography } from '@mui/material';
import { useState } from 'react';
import { api } from '../../api';
import { ErrorAlert, FormDialog } from '../../components';
import { texts } from '../../i18n';
import { useAction } from '../../session';
import type { ManagerMode } from '../../wire';

/** The master switch, for admins. */
export function ModeCard({ mode, disabled }: { mode: ManagerMode; disabled: boolean }) {
  const t = texts();
  const { busy, error, run } = useAction();
  const [confirming, setConfirming] = useState(false);
  const explanation: Record<ManagerMode, string> = { AUTO: t.automaticText, MANUAL: t.manualText };
  const choose: Record<ManagerMode, () => void> = {
    AUTO: () => void run(() => api.setMode('AUTO')),
    MANUAL: () => setConfirming(true),
  };
  return (
    <Card variant="outlined" component="section" aria-label={t.emsMode}>
      <CardContent>
        <Stack spacing={1.5}>
          <Typography variant="h6" component="h2">{t.emsMode}</Typography>
          <ToggleButtonGroup exclusive fullWidth color="primary" value={mode} disabled={disabled || busy} aria-label={t.emsMode}
            onChange={(_, value: ManagerMode | null) => value && choose[value]()}>
            <ToggleButton value="AUTO">{t.automatic}</ToggleButton>
            <ToggleButton value="MANUAL">{t.manual}</ToggleButton>
          </ToggleButtonGroup>
          <Typography variant="body2" color="textSecondary">{explanation[mode]}</Typography>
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
