import { Alert, AlertTitle } from '@mui/material';
import { formatWatts } from '../../format';
import { texts } from '../../i18n';
import type { Spare } from '../../live';

/** Whether this is a good moment to start the laundry or the dishwasher. */
export function SpareCard({ spare }: { spare: Spare }) {
  const t = texts();
  // Not a live region: a screen reader would read out every change of the number.
  if (spare.type === 'known' && spare.enough) {
    return (
      <Alert severity="success" variant="filled" role="group" aria-label={t.spare}>
        <AlertTitle sx={{ mb: 0 }}>{t.spareEnough}</AlertTitle>
        {t.spareAmount(formatWatts(spare.watts))}
      </Alert>
    );
  }
  return (
    <Alert icon={false} role="group" aria-label={t.spare} sx={{ bgcolor: 'action.hover', color: 'text.secondary' }}>
      {spare.type === 'known' ? t.spareNotEnough : t.spareUnknown}
    </Alert>
  );
}
