import { language } from './i18n';

const number = (value: number, digits: number) =>
  value.toLocaleString(language(), { minimumFractionDigits: digits, maximumFractionDigits: digits });

/** The size of a power; its direction is always given in words. */
export function formatWatts(watts: number): string {
  const size = Math.abs(watts);
  return size >= 1000 ? `${number(size / 1000, 1)} kW` : `${size} W`;
}

export const formatEnergy = (wattHours: number): string => `${number(wattHours / 1000, 1)} kWh`;

/** "3 hours ago", or nothing for something current (under 5 minutes), as in the phone app. */
export function ageText(updatedAt: number, now: number): string | undefined {
  const minutes = Math.floor((now - updatedAt) / 60_000);
  if (minutes < 5) return undefined;
  const format = new Intl.RelativeTimeFormat(language(), { numeric: 'always' });
  if (minutes < 60) return format.format(-minutes, 'minute');
  if (minutes < 24 * 60) return format.format(-Math.floor(minutes / 60), 'hour');
  return format.format(-Math.floor(minutes / (24 * 60)), 'day');
}
