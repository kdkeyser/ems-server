import { Alert, Button, CircularProgress, Divider, Paper, Stack, Typography } from '@mui/material';
import { Fragment, useEffect, useState, type ReactNode } from 'react';
import { api, ApiError, type ConfigResponse, type ConfigSchema, type FieldSchema, type Values } from '../api';
import { ErrorAlert, FormDialog } from '../components';
import { texts } from '../i18n';
import { useAction } from '../session';
import { deviceKinds, type ConfigSource, type DeviceKind } from '../wire';
import { CarConnection } from './configuration/CarConnection';
import { fieldLabel, kindTitle, problemText } from './configuration/labels';
import { SchemaForm, SchemaValues, toBody, toDraft, type Problem } from './configuration/SchemaForm';

/** How many of each kind the EMS can work with. */
const several: Record<DeviceKind, boolean> = { solar: true, charger: false, battery: false, heatPump: false, car: false };
const editable: Record<ConfigSource, boolean> = { database: true, file: false };

type Editing = {
  title: string;
  /** Where the fields are: for their labels, and in the server's problems. */
  path: string;
  prefix: string;
  fields: FieldSchema[];
  value?: Values;
  save: (body: Values) => Promise<ConfigResponse>;
};

/** The devices and settings of the EMS, for admins. Everything saved here applies at once. */
export function ConfigurationPage() {
  const t = texts();
  const { error, run } = useAction();
  const [schema, setSchema] = useState<ConfigSchema>();
  const [data, setData] = useState<ConfigResponse>();
  const [editing, setEditing] = useState<Editing>();
  const [removing, setRemoving] = useState<{ version: number; kind: DeviceKind; name: string }>();
  const load = () => run(async () => {
    const [newSchema, newData] = await Promise.all([api.configSchema(), api.config()]);
    setSchema(newSchema);
    setData(newData);
  });
  useEffect(() => void load(), []);

  if (!schema || !data) {
    return error
      ? <Stack spacing={2}><ErrorAlert code={error} /><Button onClick={() => void load()}>{t.tryAgain}</Button></Stack>
      : <CircularProgress sx={{ display: 'block', mx: 'auto' }} />;
  }

  const { config, version } = data;
  const canEdit = editable[data.source];
  const settings: Values = { strategy: config.strategy, pollIntervalMs: config.pollIntervalMs, spareFromWatts: config.spareFromWatts, peakFromWatts: config.peakFromWatts, ocpp: config.ocpp };
  // How the server talks to any charger has a section of its own, though it is stored with the settings.
  const ocppFields = schema.settings.fields.find(({ name }) => name === 'ocpp')?.fields ?? [];
  const settingsFields = schema.settings.fields.filter(({ name }) => name !== 'ocpp');
  /** They are saved all at once, so what a form doesn't show goes along unchanged. */
  const saveSettings = (changed: Values) => api.saveSettings(version, { ...settings, ...changed });
  const change = (next: Editing) => canEdit && <Button size="small" onClick={() => setEditing(next)}>{t.change}</Button>;

  const editDevice = (kind: DeviceKind, index: number): Editing => {
    const device = config.devices[kind][index];
    return {
      title: device ? device.name : t.addTitle(kindTitle(kind)),
      path: kind, prefix: `devices.${kind}[${index}].`, fields: schema.deviceKinds[kind].fields, value: device,
      save: (body) => (device ? api.replaceDevice(version, kind, device.name, body) : api.addDevice(version, kind, body)),
    };
  };

  const chargerConnection = (
    <Section title={fieldLabel('settings.ocpp')}>
      <Item actions={change({
        title: fieldLabel('settings.ocpp'), path: 'settings.ocpp', prefix: 'ocpp.', fields: ocppFields, value: config.ocpp,
        save: (ocpp) => saveSettings({ ocpp }),
      })}>
        <SchemaValues path="settings.ocpp" fields={ocppFields} value={config.ocpp} />
      </Item>
    </Section>
  );

  return (
    <Stack spacing={3}>
      <Typography variant="h5" component="h1">{t.configuration}</Typography>
      {!canEdit && <Alert severity="info">{t.configFromFile}</Alert>}
      <ErrorAlert code={error} />

      <Section title={t.gridMeter}>
        <Item actions={change({ title: t.gridMeter, path: 'grid', prefix: 'grid.', fields: schema.grid.fields, value: config.grid, save: (body) => api.saveGrid(version, body) })}>
          <SchemaValues path="grid" fields={schema.grid.fields} value={config.grid} />
        </Item>
      </Section>

      {deviceKinds.map((kind) => (
        <Fragment key={kind}>
          <Section title={kindTitle(kind)}
            action={canEdit && (several[kind] || config.devices[kind].length === 0)
              && <Button size="small" onClick={() => setEditing(editDevice(kind, config.devices[kind].length))}>{t.add}</Button>}>
            {/* A new version may have another car, so ask at once how that one is doing. */}
            {kind === 'car' && config.devices.car.length > 0 && <CarConnection key={data.version} />}
            {config.devices[kind].length === 0 && <Typography color="textSecondary">{t.none}</Typography>}
            {config.devices[kind].map((device, index) => (
              <Item key={device.name} name={device.name} actions={canEdit && (
                <>
                  {change(editDevice(kind, index))}
                  <Button size="small" color="error" onClick={() => setRemoving({ version, kind, name: device.name })}>{t.remove}</Button>
                </>
              )}>
                <SchemaValues path={kind} fields={schema.deviceKinds[kind].fields.filter(({ name }) => name !== 'name')} value={device} />
              </Item>
            ))}
          </Section>
          {kind === 'charger' && chargerConnection}
        </Fragment>
      ))}

      <Section title={t.settings}>
        <Item actions={change({
          title: t.settings, path: 'settings', prefix: '', fields: settingsFields, value: settings,
          save: saveSettings,
        })}>
          <SchemaValues path="settings" fields={settingsFields} value={settings} />
        </Item>
      </Section>

      {editing && <EditDialog editing={editing} onSaved={setData} onOutdated={() => void load()} onClose={() => setEditing(undefined)} />}
      {removing && (
        <FormDialog title={t.removeTitle(removing.name)} text={t.removeDevice[removing.kind]} submitLabel={t.remove} danger
          onSubmit={async () => {
            try {
              setData(await api.removeDevice(removing.version, removing.kind, removing.name));
            } catch (e) {
              if (isOutdated(e)) void load();
              throw e;
            }
          }} onClose={() => setRemoving(undefined)} />
      )}
    </Stack>
  );
}

function Section({ title, action, children }: { title: string; action?: ReactNode; children: ReactNode }) {
  return (
    <Stack component="section" spacing={1} aria-label={title}>
      <Stack direction="row" sx={{ justifyContent: 'space-between', alignItems: 'center' }}>
        <Typography variant="h6" component="h2">{title}</Typography>
        {action}
      </Stack>
      {children}
    </Stack>
  );
}

function Item({ name, actions, children }: { name?: string; actions: ReactNode; children: ReactNode }) {
  return (
    <Paper variant="outlined" sx={{ p: 2 }} role={name && 'group'} aria-label={name}>
      {name && <Typography sx={{ fontWeight: 600, overflowWrap: 'anywhere' }}>{name}</Typography>}
      {children}
      {actions && <><Divider sx={{ my: 1 }} /><Stack direction="row" spacing={1}>{actions}</Stack></>}
    </Paper>
  );
}

/** Someone else changed the configuration, so what this page shows is no longer right. */
const isOutdated = (e: unknown) => e instanceof ApiError && (e.code === 'config_changed' || e.code === 'device_not_found');

type EditDialogProps = { editing: Editing; onSaved: (data: ConfigResponse) => void; onOutdated: () => void; onClose: () => void };

function EditDialog({ editing: { title, path, prefix, fields, value, save }, onSaved, onOutdated, onClose }: EditDialogProps) {
  const t = texts();
  const [draft, setDraft] = useState(() => toDraft(fields, value));
  const [problems, setProblems] = useState<Problem[]>([]);

  const submit = async () => {
    setProblems([]);
    try {
      const { body, problems: unreadable } = toBody(fields, draft, prefix);
      if (unreadable.length > 0) {
        setProblems(unreadable);
        throw new ApiError(422, 'invalid_input');
      }
      onSaved(await save(body));
    } catch (e) {
      if (e instanceof ApiError && e.fields.length > 0) setProblems(e.fields);
      if (isOutdated(e)) onOutdated();
      throw e;
    }
  };

  const known = new Set(paths(fields, prefix));
  const here = problems.filter(({ field }) => known.has(field));
  const elsewhere = problems.filter(({ field }) => !known.has(field));
  return (
    <FormDialog title={title} submitLabel={t.save} onSubmit={submit} onClose={onClose}>
      {elsewhere.length > 0 && (
        <Alert severity="error">
          {elsewhere.map(({ field, code }) => <div key={field + code}>{place(field)}: {problemText(code)}</div>)}
        </Alert>
      )}
      <SchemaForm path={path} fields={fields} value={draft} onChange={setDraft}
        problems={Object.fromEntries(here.map(({ field, code }) => [field.slice(prefix.length), code]))} />
    </FormDialog>
  );
}

const paths = (fields: FieldSchema[], prefix: string): string[] =>
  fields.flatMap(({ name, fields: nested }) => [prefix + name, ...paths(nested ?? [], `${prefix}${name}.`)]);

/** Names the place of a problem outside this form, such as `devices.charger[0].host`. */
function place(field: string): string {
  const [, kindName, rest] = /^devices\.(\w+)(?:\[\d+\])?\.?(.*)$/.exec(field) ?? [];
  const kind = deviceKinds.find((known) => known === kindName);
  if (kind) return kindTitle(kind) + (rest ? `, ${fieldLabel(`${kind}.${rest}`)}` : '');
  return field.startsWith('grid.') ? `${texts().gridMeter}, ${fieldLabel(field)}` : fieldLabel(`settings.${field}`);
}
