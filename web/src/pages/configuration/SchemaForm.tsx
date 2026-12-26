import { Box, FormControlLabel, FormHelperText, MenuItem, Stack, Switch, TextField, Typography } from '@mui/material';
import { useId } from 'react';
import type { FieldSchema, Values } from '../../api';
import { texts } from '../../i18n';
import { fieldHint, fieldLabel, problemText, valueLabel, type ProblemCode } from './labels';

/** What is typed so far. Numbers stay text until they are sent. */
export type Draft = { [name: string]: string | boolean | Draft };
export type Problem = { field: string; code: ProblemCode };

export function toDraft(fields: FieldSchema[], value: Values = {}): Draft {
  return Object.fromEntries(fields.map((field) => [field.name, draftOf(field, value[field.name])]));
}

function draftOf(field: FieldSchema, value: unknown): Draft[string] {
  switch (field.type) {
    case 'boolean': return value === true;
    case 'object': return toDraft(field.fields ?? [], (value ?? {}) as Values);
    case 'enum': return String(value ?? field.enumValues?.[0] ?? '');
    case 'string': case 'int': case 'long': case 'double': return String(value ?? '');
  }
}

/** What to send. An empty optional field is left out, so that the server uses its default. */
export function toBody(fields: FieldSchema[], draft: Draft, path = ''): { body: Values; problems: Problem[] } {
  const body: Values = {};
  const problems: Problem[] = [];
  for (const field of fields) {
    const value = draft[field.name];
    const at = path + field.name;
    if (field.type === 'object') {
      const nested = toBody(field.fields ?? [], value as Draft, `${at}.`);
      body[field.name] = nested.body;
      problems.push(...nested.problems);
      continue;
    }
    const text = typeof value === 'string' ? value.trim() : value;
    if (text === '' && !field.required) continue;
    switch (field.type) {
      case 'string': case 'boolean': case 'enum':
        body[field.name] = text;
        break;
      case 'int': case 'long': case 'double': {
        const pattern = field.type === 'double' ? /^-?\d+([.,]\d+)?$/ : /^-?\d+$/;
        if (text === '') problems.push({ field: at, code: 'required' });
        else if (!pattern.test(String(text))) problems.push({ field: at, code: 'not_a_number' });
        else body[field.name] = Number(String(text).replace(',', '.'));
      }
    }
  }
  return { body, problems };
}

type FormProps = {
  /** Where these fields are, for their labels. */
  path: string;
  fields: FieldSchema[];
  value: Draft;
  /** By the field's path within this form. */
  problems: Record<string, ProblemCode>;
  onChange: (value: Draft) => void;
};

/** A form for anything the server's schema describes, so a new device type or field needs no change here. */
export function SchemaForm({ path, fields, value, problems, onChange }: FormProps) {
  return (
    <Stack spacing={2}>
      {fields.map((field) => (
        <Field key={field.name} path={`${path}.${field.name}`} field={field} value={value[field.name]!} problem={problems[field.name]}
          problems={problems} onChange={(changed) => onChange({ ...value, [field.name]: changed })} />
      ))}
    </Stack>
  );
}

type FieldProps = {
  path: string; field: FieldSchema; value: Draft[string]; problem?: ProblemCode;
  problems: FormProps['problems']; onChange: (value: Draft[string]) => void;
};

function Field({ path, field, value, problem, problems, onChange }: FieldProps) {
  const id = useId();
  const label = fieldLabel(path);
  const hint = [problem && problemText(problem), fieldHint(path)].filter(Boolean).join(' ');
  const common = { id, label, required: field.required, error: !!problem, helperText: hint, fullWidth: true };
  switch (field.type) {
    case 'boolean':
      return (
        <div>
          <FormControlLabel label={label} control={<Switch checked={value === true} onChange={(e) => onChange(e.target.checked)} />} />
          {hint && <FormHelperText error={!!problem}>{hint}</FormHelperText>}
        </div>
      );
    case 'enum':
      return (
        <TextField {...common} select value={value} onChange={(e) => onChange(e.target.value)}>
          {field.enumValues?.map((option) => <MenuItem key={option} value={option}>{valueLabel(option)}</MenuItem>)}
        </TextField>
      );
    case 'object':
      return (
        <Stack spacing={1.5} role="group" aria-label={label}>
          <Typography variant="subtitle2" component="p">{label}</Typography>
          {hint && <FormHelperText error={!!problem}>{hint}</FormHelperText>}
          <Box sx={{ pl: 2 }}>
            <SchemaForm path={path} fields={field.fields ?? []} value={value as Draft} problems={within(problems, field.name)} onChange={onChange} />
          </Box>
        </Stack>
      );
    case 'string': case 'int': case 'long': case 'double':
      return (
        <TextField {...common} value={value} onChange={(e) => onChange(e.target.value)} autoComplete="off"
          helperText={hint || (field.required ? undefined : texts().optional)}
          slotProps={{ htmlInput: { inputMode: field.type === 'string' ? undefined : field.type === 'double' ? 'decimal' : 'numeric' } }} />
      );
  }
}

const within = (problems: FormProps['problems'], name: string): FormProps['problems'] =>
  Object.fromEntries(Object.entries(problems).filter(([at]) => at.startsWith(`${name}.`)).map(([at, code]) => [at.slice(name.length + 1), code]));

/** The same fields, only to read. */
export function SchemaValues({ path, fields, value }: { path: string; fields: FieldSchema[]; value: Values }) {
  const t = texts();
  const shown = (field: FieldSchema): string => {
    const current = value[field.name];
    if (current === null || current === undefined || current === '') return '—';
    switch (field.type) {
      case 'boolean': return current ? t.yes : t.no;
      case 'enum': return valueLabel(String(current));
      case 'string': case 'int': case 'long': case 'double': case 'object': return String(current);
    }
  };
  return (
    <>
      {fields.map((field) => field.type === 'object'
        ? (
          <div key={field.name}>
            <Typography variant="subtitle2" component="p" sx={{ mt: 1 }}>{fieldLabel(`${path}.${field.name}`)}</Typography>
            <Box sx={{ pl: 2 }}>
              <SchemaValues path={`${path}.${field.name}`} fields={field.fields ?? []} value={(value[field.name] ?? {}) as Values} />
            </Box>
          </div>
        ) : (
          <Stack key={field.name} direction="row" spacing={2} sx={{ justifyContent: 'space-between' }}>
            <Typography variant="body2" color="textSecondary">{fieldLabel(`${path}.${field.name}`)}</Typography>
            <Typography variant="body2" sx={{ textAlign: 'right', overflowWrap: 'anywhere' }}>{shown(field)}</Typography>
          </Stack>
        ))}
    </>
  );
}
