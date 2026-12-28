import { language } from './i18n';
import type { HistoryPeriod } from './wire';

/** Days start at midnight at home, wherever the browser is; as HOME_ZONE on the server. */
export const HOME_ZONE = 'Europe/Brussels';

/** A calendar day, "2026-12-26". Calculated with as UTC midnight, so that no time zone can shift it. */
export type Day = string;
const asDate = (day: Day) => new Date(`${day}T00:00:00Z`);
const asDay = (date: Date): Day => date.toISOString().slice(0, 10);

export const today = (): Day => new Intl.DateTimeFormat('sv-SE', { timeZone: HOME_ZONE }).format(Date.now());

/** The day in an address someone may have typed, or undefined if it isn't one the server has a history for. */
export function toDay(text: string | null): Day | undefined {
  if (!text || !/^20\d\d-\d\d-\d\d$/.test(text)) return undefined;
  const date = asDate(text);
  return !Number.isNaN(date.getTime()) && asDay(date) === text ? text : undefined;
}

export function startOf(period: HistoryPeriod, day: Day): Day {
  const date = asDate(day);
  switch (period) {
    case 'day': break;
    case 'week': date.setUTCDate(date.getUTCDate() - ((date.getUTCDay() + 6) % 7)); break;
    case 'month': date.setUTCDate(1); break;
    case 'year': date.setUTCMonth(0, 1); break;
  }
  return asDay(date);
}

/** The first day of the period that lies `steps` further. */
export function move(period: HistoryPeriod, day: Day, steps: number): Day {
  const date = asDate(startOf(period, day));
  switch (period) {
    case 'day': date.setUTCDate(date.getUTCDate() + steps); break;
    case 'week': date.setUTCDate(date.getUTCDate() + 7 * steps); break;
    case 'month': date.setUTCMonth(date.getUTCMonth() + steps); break;
    case 'year': date.setUTCFullYear(date.getUTCFullYear() + steps); break;
  }
  return asDay(date);
}

const format = (options: Intl.DateTimeFormatOptions) => new Intl.DateTimeFormat(language(), { timeZone: 'UTC', ...options });

export function periodTitle(period: HistoryPeriod, day: Day): string {
  const from = asDate(startOf(period, day));
  switch (period) {
    case 'day': return format({ weekday: 'short', day: 'numeric', month: 'long', year: 'numeric' }).format(from);
    case 'week': {
      const last = new Date(from);
      last.setUTCDate(last.getUTCDate() + 6);
      return format({ day: 'numeric', month: 'short', year: 'numeric' }).formatRange(from, last);
    }
    case 'month': return format({ month: 'long', year: 'numeric' }).format(from);
    case 'year': return format({ year: 'numeric' }).format(from);
  }
}

/** The name of one bar: short under a chart, long where there is room. */
export function barName(period: HistoryPeriod, day: Day, long: boolean): string {
  switch (period) {
    case 'day':
    case 'week': return format(long ? { weekday: 'short', day: 'numeric', month: 'short' } : { weekday: 'short' }).format(asDate(day));
    case 'month': return format(long ? { weekday: 'short', day: 'numeric', month: 'short' } : { day: 'numeric' }).format(asDate(day));
    case 'year': return format({ month: long ? 'long' : 'short' }).format(asDate(day));
  }
}

/** A moment as the clock at home shows it, "14:05". */
export const clock = (date: Date): string =>
  new Intl.DateTimeFormat(language(), { timeZone: HOME_ZONE, hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }).format(date);

/** "8 December at 20:15", by the clock at home. */
export const dayAndTime = (at: number): string =>
  new Intl.DateTimeFormat(language() === 'nl' ? 'nl-BE' : 'en-GB', { timeZone: HOME_ZONE, day: 'numeric', month: 'long', hour: '2-digit', minute: '2-digit' }).format(at);

/** The moment at which clocks at home show `text`, "2026-12-26T22:31", or undefined if it isn't one. */
export function homeMoment(text: string | null): number | undefined {
  if (!text || !/^20\d\d-\d\d-\d\dT\d\d:\d\d$/.test(text)) return undefined;
  const asUtc = Date.parse(`${text}Z`);
  if (Number.isNaN(asUtc)) return undefined;
  const ahead = (at: number) => Date.parse(`${homeClock(at)}Z`) - at;
  const minute = asUtc - ahead(asUtc);
  return asUtc - ahead(minute);
}

/** What clocks at home show at `at`, to the minute, as a date and time field has it. */
export const homeClock = (at: number): string =>
  new Intl.DateTimeFormat('sv-SE', { timeZone: HOME_ZONE, dateStyle: 'short', timeStyle: 'short' }).format(at).replace(' ', 'T');
