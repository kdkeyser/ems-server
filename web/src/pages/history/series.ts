import type { Theme } from '@mui/material';
import type { EnergyBar } from '../../api';

/**
 * One colour per device, the same in every chart. Chosen to stay apart for colour-blind people, in the
 * order the charts put them next to each other; check them again when changing one.
 */
const colors = {
  grid: { light: '#257de0', dark: '#338ced' },
  heatpump: { light: '#f47230', dark: '#e76624' },
  battery: { light: '#00b894', dark: '#00a888' },
  solar: { light: '#f2a600', dark: '#d28e05' },
  charger: { light: '#ee7fac', dark: '#e24d8b' },
  house: { light: '#6a4ce2', dark: '#9887ef' },
};
export type Source = keyof typeof colors;

export const color = (source: Source) => `var(--ems-${source})`;

/** Defines what [color] refers to, for everything inside. */
export const colorVariables = (theme: Theme) => {
  const variables = (mode: 'light' | 'dark') => Object.fromEntries(Object.entries(colors).map(([name, value]) => [`--ems-${name}`, value[mode]]));
  return { ...variables('light'), ...theme.applyStyles('dark', variables('dark')) };
};

/** Everything the house used, charger and heat pump included, as on Home. Unknown without a grid meter. */
export const houseWh = (bar: EnergyBar): number | null =>
  bar.gridImportWh === null || bar.gridExportWh === null ? null : Math.max(0,
    (bar.solarWh ?? 0) + bar.gridImportWh - bar.gridExportWh - (bar.batteryChargedWh ?? 0) + (bar.batteryDischargedWh ?? 0));

/** What the house used besides the charger and the heat pump. */
export function restWh(bar: EnergyBar): number | null {
  const house = houseWh(bar);
  return house === null ? null : Math.max(0, house - (bar.chargerWh ?? 0) - (bar.heatpumpWh ?? 0));
}

/** The sum over the bars that have a value, or null when none has. */
export function total(bars: EnergyBar[], value: (bar: EnergyBar) => number | null): number | null {
  const known = bars.map(value).filter((wh) => wh !== null);
  return known.length ? known.reduce((a, b) => a + b, 0) : null;
}
