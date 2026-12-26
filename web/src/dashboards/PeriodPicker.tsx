import { MenuItem, Stack, TextField } from '@mui/material';
import { today } from '../dates';
import { oneOf } from '../wire';
import { isValid } from './rules';
import { texts } from './texts';
import { ranges, type Period } from './types';

type Props = { value: Period | null; onChange: (period: Period | null) => void; /** Offers the dashboard's period too, as null. */ orDashboard?: boolean };

export function PeriodPicker({ value, onChange, orDashboard = false }: Props) {
  const t = texts();
  const chosen = value === null ? 'dashboard' : value.type === 'fixed' ? 'fixed' : value.range;
  const choose = (next: string) => {
    if (next === 'dashboard') onChange(null);
    else if (next === 'fixed') onChange({ type: 'fixed', from: `${today().slice(0, 8)}01`, to: today() });
    else {
      const range = oneOf(ranges, next);
      if (range) onChange({ type: 'relative', range });
    }
  };
  const date = (label: string, field: 'from' | 'to') => value?.type === 'fixed' && (
    <TextField
      label={label} type="date" size="small" value={value[field]} error={!isValid(value)} slotProps={{ inputLabel: { shrink: true } }}
      onChange={(e) => onChange({ ...value, [field]: e.target.value })}
    />
  );
  return (
    <Stack direction="row" sx={{ flexWrap: 'wrap', gap: 1 }}>
      <TextField select label={t.period} size="small" value={chosen} onChange={(e) => choose(e.target.value)} sx={{ minWidth: 190 }}>
        {orDashboard && <MenuItem value="dashboard">{t.periodOfDashboard}</MenuItem>}
        {ranges.map((range) => <MenuItem key={range} value={range}>{t.ranges[range]}</MenuItem>)}
        <MenuItem value="fixed">{t.twoDates}</MenuItem>
      </TextField>
      {date(t.from, 'from')}
      {date(t.to, 'to')}
    </Stack>
  );
}
