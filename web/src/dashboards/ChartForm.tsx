import {
  Box, Button, Checkbox, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, MenuItem, Stack, TextField, ToggleButton,
  ToggleButtonGroup, Typography, useMediaQuery,
} from '@mui/material';
import { oneOf } from '../wire';
import { ChartView } from './ChartView';
import { PeriodPicker } from './PeriodPicker';
import { allowedSteps, allowsCalculation, allowsStacking, fit, isValid, MAX_MEASUREMENTS, measurementsOf, settle, titleOf, toggle, withKind } from './rules';
import { texts } from './texts';
import { calculations, measurements, steps, styles, type Chart, type Content, type Period, type Style } from './types';

/** Passes on what was picked in a list, when it is one of the `known` values. */
const picked = <T extends string>(known: readonly T[], change: (value: T) => void) => (e: { target: { value: string } }) => {
  const value = oneOf(known, e.target.value);
  if (value) change(value);
};

type Props = { heading: string; chart: Chart; dashboardPeriod: Period; onChange: (chart: Chart) => void; onDone: (chart: Chart) => void; onClose: () => void };

/** All choices of one chart, with the chart itself above them. Offers only what goes together. */
export function ChartForm({ heading, chart: draft, dashboardPeriod, onChange, onDone, onClose }: Props) {
  const t = texts();
  const phone = useMediaQuery('(max-width: 600px)');
  const period = draft.period ?? dashboardPeriod;
  const content = fit(draft.content, period);
  const chosen = measurementsOf(content);

  const change = (next: Partial<Chart>) => {
    const made = { ...draft, content, ...next };
    onChange({ ...made, content: fit(made.content, made.period ?? dashboardPeriod) });
  };
  const changeContent = (next: Content) => change({ content: settle(next) });

  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md" fullScreen={phone}>
      <DialogTitle>{heading}</DialogTitle>
      <DialogContent>
        <Stack spacing={2}>
          {/* In sight while choosing, where there is room for both. */}
          <Box sx={{ '@media (min-width: 601px) and (min-height: 800px)': { position: 'sticky', top: 0, zIndex: 2, bgcolor: 'background.paper' } }}>
            <ChartView title={draft.title} content={content} period={period} />
          </Box>
          <Choice label={t.kind} value={content.type} options={[['over_time', t.kinds.over_time], ['heatmap', t.kinds.heatmap]]} onChange={(kind) => changeContent(withKind(content, kind))} />
          {content.type === 'over_time' ? (
            <Box component="fieldset" sx={{ border: 0, p: 0, m: 0 }}>
              <Typography component="legend" variant="caption" color="textSecondary">{t.measurements}</Typography>
              <Box sx={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fill, minmax(170px, 1fr))' }}>
                {measurements.map((m) => (
                  <FormControlLabel
                    key={m} label={t.measurement[m]} disabled={!chosen.includes(m) && chosen.length >= MAX_MEASUREMENTS && m !== 'battery_level'}
                    control={<Checkbox size="small" checked={chosen.includes(m)} onChange={() => changeContent({ ...content, measurements: toggle(chosen, m) })} />}
                  />
                ))}
              </Box>
            </Box>
          ) : (
            <TextField select size="small" label={t.measurements} value={content.measurement} onChange={picked(measurements, (measurement) => changeContent({ ...content, measurement }))}>
              {measurements.map((m) => <MenuItem key={m} value={m}>{t.measurement[m]}</MenuItem>)}
            </TextField>
          )}
          <Box sx={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(190px, 1fr))', gap: 2 }}>
            <TextField
              select size="small" label={t.calculation} value={content.calculation} onChange={picked(calculations, (calculation) => changeContent({ ...content, calculation }))}
              helperText={content.calculation === 'lowest' || content.calculation === 'highest' ? t.extremesHint : undefined}
            >
              {calculations.filter((c) => allowsCalculation(content, c)).map((c) => <MenuItem key={c} value={c}>{t.calculations[c]}</MenuItem>)}
            </TextField>
            {content.type === 'over_time' && (
              <TextField select size="small" label={t.step} value={content.step} onChange={picked(steps, (step) => changeContent({ ...content, step }))}>
                {allowedSteps(period).map((step) => <MenuItem key={step} value={step}>{t.steps[step]}</MenuItem>)}
              </TextField>
            )}
          </Box>
          {content.type === 'over_time' && (
            <Stack direction="row" sx={{ flexWrap: 'wrap', gap: 2, alignItems: 'end' }}>
              <Choice<Style> label={t.style} value={content.style} options={styles.map((style) => [style, t.styles[style]])} onChange={(style) => changeContent({ ...content, style })} />
              {allowsStacking(content) && (
                <FormControlLabel label={t.stacked} control={<Checkbox size="small" checked={content.stacked} onChange={(_, stacked) => changeContent({ ...content, stacked })} />} />
              )}
            </Stack>
          )}
          <PeriodPicker orDashboard value={draft.period} onChange={(next) => change({ period: next })} />
          <TextField
            size="small" label={t.title} value={draft.title} placeholder={titleOf({ title: '', content })} helperText={t.titleHint}
            onChange={(e) => change({ title: e.target.value })} slotProps={{ htmlInput: { maxLength: 80 }, inputLabel: { shrink: true } }}
          />
          <FormControlLabel label={t.wide} control={<Checkbox size="small" checked={draft.wide} onChange={(_, wide) => change({ wide })} />} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>{t.cancel}</Button>
        <Button variant="contained" disabled={!chosen.length || !isValid(period)} onClick={() => onDone({ ...draft, content })}>{t.apply}</Button>
      </DialogActions>
    </Dialog>
  );
}

type ChoiceProps<T extends string> = { label: string; value: T; options: [T, string][]; onChange: (value: T) => void };

function Choice<T extends string>({ label, value, options, onChange }: ChoiceProps<T>) {
  return (
    <Box>
      <Typography variant="caption" component="div" color="textSecondary">{label}</Typography>
      <ToggleButtonGroup exclusive size="small" color="primary" aria-label={label} value={value} onChange={(_, next: T | null) => next && onChange(next)}>
        {options.map(([option, name]) => <ToggleButton key={option} value={option}>{name}</ToggleButton>)}
      </ToggleButtonGroup>
    </Box>
  );
}
