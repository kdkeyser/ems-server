import { readdirSync, readFileSync } from 'node:fs';
import { expect, test } from 'vitest';

test('only App.tsx knows this feature, so that it can be removed (docs/dashboards.md)', () => {
  const files = readdirSync('src', { recursive: true, encoding: 'utf8' }).filter((file) => /\.tsx?$/.test(file) && !file.startsWith('dashboards/'));
  expect(files.length).toBeGreaterThan(20);
  const using = files.filter((file) => /['"/]dashboards['"/]|echarts/i.test(readFileSync(`src/${file}`, 'utf8')));
  expect(using.sort()).toEqual(['App.tsx', 'test/roles.test.tsx']);
});
