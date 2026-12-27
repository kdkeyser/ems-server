import { Alert, Box, CircularProgress, Stack } from '@mui/material';
import { texts } from '../i18n';
import { useLive } from '../live';
import { useSession } from '../session';
import { Charging } from './home/Charging';
import { EnergyFlow } from './home/EnergyFlow';
import { ModeCard } from './home/ModeCard';

export function HomePage() {
  const { me } = useSession();
  const { state, lost } = useLive();
  return (
    <Stack spacing={2}>
      {lost && <Alert severity="warning">{texts().connectionLost}</Alert>}
      {!state && <CircularProgress sx={{ alignSelf: 'center', my: 4 }} />}
      {state && (
        <>
          {/* Old values stay readable, but look old. */}
          <Box sx={{ opacity: lost ? 0.5 : 1 }}><EnergyFlow status={state.status} storingHeat={state.storingHeat} lost={lost} /></Box>
          {state.amps && <Charging live={state} amps={state.amps} disabled={lost} />}
          {/* Only for those who can change it; to others the mode is of no use. */}
          {me.permissions.includes('CHANGE_MODE') && <ModeCard mode={state.mode} disabled={lost} />}
        </>
      )}
    </Stack>
  );
}
