import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState } from 'react';
import { describe, expect, test } from 'vitest';
import type { FieldSchema } from '../api';
import { fieldLabel, labels, valueLabels } from '../pages/configuration/labels';
import { SchemaForm, toBody, toDraft } from '../pages/configuration/SchemaForm';
import { language } from './helpers';
import schema from './schema.json';

const field = (name: string, type: FieldSchema['type'], more: Partial<FieldSchema> = {}): FieldSchema => ({ name, type, required: true, nullable: false, ...more });
const fields = [
  field('host', 'string'),
  field('port', 'int', { required: false }),
  field('factor', 'double'),
  field('enabled', 'boolean'),
  field('kind', 'enum', { enumValues: ['a', 'b'] }),
  field('range', 'object', { fields: [field('min', 'double'), field('max', 'double')] }),
];

function Form({ value, onBody }: { value?: Record<string, unknown>; onBody: (result: ReturnType<typeof toBody>) => void }) {
  const [draft, setDraft] = useState(() => toDraft(fields, value));
  return (
    <>
      <SchemaForm path="test" fields={fields} value={draft} problems={{}} onChange={setDraft} />
      <button onClick={() => onBody(toBody(fields, draft))}>send</button>
    </>
  );
}

describe('a form made from the schema', () => {
  async function fillIn(typed: Record<string, string>, value?: Record<string, unknown>) {
    const user = userEvent.setup();
    let result!: ReturnType<typeof toBody>;
    render(<Form value={value} onBody={(r) => { result = r; }} />);
    for (const [label, text] of Object.entries(typed)) {
      const input = screen.getByRole('textbox', { name: new RegExp(`^${label}`) });
      await user.clear(input);
      if (text) await user.type(input, text);
    }
    return { user, send: async () => { await user.click(screen.getByText('send')); return result; } };
  }

  test('sends every kind of field in its own type', async () => {
    const { user, send } = await fillIn({ host: ' 10.0.0.1 ', port: '502', factor: '1,5', min: '6', max: '32' });
    await user.click(screen.getByRole('switch', { name: 'enabled' }));
    await user.click(screen.getByRole('combobox', { name: /^kind/ }));
    await user.click(screen.getByRole('option', { name: 'b' }));
    expect(await send()).toEqual({
      body: { host: '10.0.0.1', port: 502, factor: 1.5, enabled: true, kind: 'b', range: { min: 6, max: 32 } }, problems: [],
    });
  });

  test('shows the current values, and leaves out an optional field that is emptied', async () => {
    const value = { host: 'h', port: 1, factor: 0.5, enabled: true, kind: 'b', range: { min: 6, max: 16 } };
    const { send } = await fillIn({ port: '' }, value);
    const { port: _, ...rest } = value;
    expect(await send()).toEqual({ body: rest, problems: [] });
  });

  test('a number that is missing or is no number is reported at its field', async () => {
    const { send } = await fillIn({ host: 'h', port: '1.5', factor: '', min: 'six', max: '1e3' });
    expect((await send()).problems).toEqual([
      { field: 'port', code: 'not_a_number' }, { field: 'factor', code: 'required' },
      { field: 'range.min', code: 'not_a_number' }, { field: 'range.max', code: 'not_a_number' },
    ]);
  });
});

describe('labels', () => {
  const all: { path: string; values: string[] }[] = [];
  const walk = (path: string, list: FieldSchema[]) => {
    for (const f of list) {
      all.push({ path: `${path}.${f.name}`, values: f.enumValues ?? [] });
      walk(`${path}.${f.name}`, f.fields ?? []);
    }
  };
  walk('grid', schema.grid.fields as FieldSchema[]);
  walk('settings', schema.settings.fields as FieldSchema[]);
  for (const [kind, { fields: list }] of Object.entries(schema.deviceKinds)) walk(kind, list as FieldSchema[]);

  test.each(['en', 'nl'] as const)('every field and choice of today has a label in %s', (lang) => {
    expect(all.length).toBeGreaterThan(30);
    expect(all.map(({ path }) => path).filter((path) => !(path in labels[lang]))).toEqual([]);
    expect(all.flatMap(({ values }) => values).filter((value) => !(value in valueLabels[lang]))).toEqual([]);
  });

  test('a field that is new shows its technical name', () => {
    expect(fieldLabel('charger.brandNew')).toBe('brandNew');
    language('nl');
    expect(fieldLabel('charger.name')).toBe('Naam');
  });
});
