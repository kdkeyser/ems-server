import { expect, test } from 'vitest';
import { ageText, formatEnergy, formatWatts } from '../format';
import { language } from './helpers';

test('powers are short and without a sign', () => {
  expect([0, 950, -950, 1000, 1449, -11040].map(formatWatts)).toEqual(['0 W', '950 W', '950 W', '1.0 kW', '1.4 kW', '11.0 kW']);
});

test('Dutch uses a decimal comma', () => {
  language('nl-BE');
  expect(formatWatts(1400)).toBe('1,4 kW');
  expect(formatEnergy(7456)).toBe('7,5 kWh');
});

const MINUTE = 60_000;
const ages: [number, string | undefined, string | undefined][] = [
  [-MINUTE, undefined, undefined],
  [4.9 * MINUTE, undefined, undefined],
  [5 * MINUTE, '5 minutes ago', '5 minuten geleden'],
  [60 * MINUTE, '1 hour ago', '1 uur geleden'],
  [24 * 60 * MINUTE - 1, '23 hours ago', '23 uur geleden'],
  [24 * 60 * MINUTE, '1 day ago', '1 dag geleden'],
  [50 * 60 * MINUTE, '2 days ago', '2 dagen geleden'],
];
test.each(ages)('an age of %d ms', (age, english, dutch) => {
  expect(ageText(0, age)).toBe(english);
  language('nl-BE');
  expect(ageText(0, age)).toBe(dutch);
});
