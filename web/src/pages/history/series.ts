import type { Theme } from '@mui/material';
import type { EnergyBar } from '../../api';

/**
 * One colour per device, the same in every chart. Chosen to stay apart for colour-blind people, in the
 * order the charts put them next to each other; check them again when changing one.
 */
export const colors = {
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

/**
 * Whether the house used more than `houseWh` says: it isn't known for all the time there are readings of, while the
 * charger's and heat pump's amounts are of the whole time. What is shown of the house is then the least it can be.
 */
export const houseIsPartial = (bar: EnergyBar): boolean => bar.houseWh !== null && bar.houseMissingMinutes > 0;

/** What the house used besides the charger and the heat pump. */
export const restWh = (bar: EnergyBar): number | null =>
  bar.houseWh === null ? null : Math.max(0, bar.houseWh - (bar.chargerWh ?? 0) - (bar.heatpumpWh ?? 0));

/** The sum over the bars that have a value, or null when none has. */
export function total(bars: EnergyBar[], value: (bar: EnergyBar) => number | null): number | null {
  const known = bars.map(value).filter((wh) => wh !== null);
  return known.length ? known.reduce((a, b) => a + b, 0) : null;
}
