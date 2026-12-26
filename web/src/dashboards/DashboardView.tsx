import { Alert, Box, Button, Card, CardActions, CardContent, Checkbox, CircularProgress, FormControlLabel, Stack, TextField, Typography } from '@mui/material';
import { useContext, useEffect, useState } from 'react';
import { useNavigate } from 'react-router';
import { SessionContext } from '../session';
import { dashboards, failureOf, signedOut, type Failure } from './api';
import { ChartForm } from './ChartForm';
import { ChartView } from './ChartView';
import { Confirm, useRequest } from './Confirm';
import { useLeaveGuard } from './leaving';
import { zoomName } from './options';
import { PeriodPicker } from './PeriodPicker';
import { isValid, MAX_CHARTS, newChart, nextId } from './rules';
import { texts } from './texts';
import type { Chart, Dashboard, DashboardBody, Exact, Period } from './types';

/** One dashboard: loads it, then shows or edits it. */
export function DashboardView({ id, startEditing }: { id: number; startEditing: boolean }) {
  const t = texts();
  const session = useContext(SessionContext);
  const navigate = useNavigate();
  const [dashboard, setDashboard] = useState<Dashboard>();
  const [failure, setFailure] = useState<Failure>();
  const [editing, setEditing] = useState(startEditing);
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    // Only this once: not again when the page is reloaded or returned to.
    if (startEditing) void navigate(`/dashboards?id=${id}`, { replace: true });
  }, []);
  useEffect(() => {
    let outdated = false;
    dashboards.get(id).then((loaded) => { if (!outdated) setDashboard(loaded); }, (e: unknown) => {
      if (outdated) return;
      if (signedOut(e)) session?.signedOut();
      else setFailure(failureOf(e));
    });
    return () => { outdated = true; };
  }, [id, attempt]);

  if (failure) return <Alert severity="error">{t.failures[failure]}</Alert>;
  if (!dashboard) return <CircularProgress sx={{ alignSelf: 'center' }} />;
  return editing && dashboard.mine
    ? <Editor dashboard={dashboard} onSaved={(saved) => { setDashboard(saved); setEditing(false); }} onCancel={() => { setEditing(false); setDashboard(undefined); setAttempt((n) => n + 1); }} />
    : <Viewer dashboard={dashboard} onEdit={() => setEditing(true)} />;
}

const copyOf = (body: DashboardBody): DashboardBody => ({ ...body, name: texts().copyName(body.name.slice(0, 70)), shared: false });

function Viewer({ dashboard, onEdit }: { dashboard: Dashboard; onEdit: () => void }) {
  const t = texts();
  const navigate = useNavigate();
  const [period, setPeriod] = useState(dashboard.period);
  /** Every range zoomed in to, the last one is shown. */
  const [zooms, setZooms] = useState<Exact[]>([]);
  const zoom = zooms.at(-1);
  const [removing, setRemoving] = useState(false);
  const { busy, error: failure, run } = useRequest();
  return (
    <>
      <Typography variant="h5" component="h1" sx={{ overflowWrap: 'anywhere' }}>{dashboard.name}</Typography>
      {!dashboard.mine && <Typography variant="body2" color="textSecondary">{t.sharedBy(dashboard.owner)}</Typography>}
      <Stack direction="row" sx={{ flexWrap: 'wrap', gap: 1, alignItems: 'center' }}>
        <PeriodPicker value={period} onChange={(next) => { if (next) { setPeriod(next); setZooms([]); } }} />
        {dashboard.mine && <Button variant="outlined" onClick={onEdit}>{t.edit}</Button>}
        <Button disabled={busy} onClick={() => void run(async () => { const copy = await dashboards.add(copyOf(dashboard)); void navigate(`/dashboards?id=${copy.id}`); })}>{t.copy}</Button>
        {dashboard.mine && <Button color="error" onClick={() => setRemoving(true)}>{t.remove}</Button>}
      </Stack>
      {failure && <Alert severity="error">{t.failures[failure]}</Alert>}
      {!dashboard.charts.length && <Alert severity="info">{t.noCharts}</Alert>}
      {zoom ? (
        <Stack direction="row" sx={{ flexWrap: 'wrap', gap: 1, alignItems: 'center', position: 'sticky', top: 0, zIndex: 1, bgcolor: 'background.default' }}>
          <Typography role="status">{t.zoomedIn} {zoomName(zoom)}</Typography>
          <Button size="small" onClick={() => setZooms(zooms.slice(0, -1))}>{t.zoomBack}</Button>
          <Button size="small" onClick={() => setZooms([])}>{t.zoomReset}</Button>
        </Stack>
      ) : dashboard.charts.some((chart) => chart.content.type === 'over_time') && (
        <Typography variant="body2" color="textSecondary">{t.dragToZoom}</Typography>
      )}
      <Charts charts={dashboard.charts} period={period} zoom={zoom} onZoom={(range) => setZooms([...zooms, range])} />
      {removing && (
        <Confirm
          title={t.removeTitle(dashboard.name)} text={t.removeText} yes={t.remove} onClose={() => setRemoving(false)}
          onYes={async () => { await dashboards.remove(dashboard.id); void navigate('/dashboards', { replace: true }); }}
        />
      )}
    </>
  );
}

type ChartsProps = { charts: Chart[]; period: Period; zoom?: Exact; onZoom?: (range: Exact) => void; actions?: (chart: Chart, index: number) => React.ReactNode };

function Charts({ charts, period, zoom, onZoom, actions }: ChartsProps) {
  // An hour-by-weekday chart says nothing about a few hours, so it stays as it is.
  const periodOf = ({ content, period: own }: Chart) => (content.type === 'over_time' && zoom) || (own ?? period);
  return (
    <Box sx={{ display: 'grid', gridTemplateColumns: { xs: 'minmax(0, 1fr)', md: 'repeat(2, minmax(0, 1fr))' }, gap: 2 }}>
      {charts.map((chart, index) => (
        <Card key={chart.id} variant="outlined" sx={{ gridColumn: chart.wide ? '1 / -1' : undefined }}>
          <CardContent><ChartView title={chart.title} content={chart.content} period={periodOf(chart)} onZoom={onZoom} /></CardContent>
          {actions && <CardActions sx={{ flexWrap: 'wrap' }}>{actions(chart, index)}</CardActions>}
        </Card>
      ))}
    </Box>
  );
}

function Editor({ dashboard, onSaved, onCancel }: { dashboard: Dashboard; onSaved: (saved: Dashboard) => void; onCancel: () => void }) {
  const t = texts();
  const [draft, setDraft] = useState<DashboardBody>(() => {
    const { name, shared, period, charts } = dashboard;
    return { name, shared, period, charts };
  });
  /** The chart in the form, before and after; it is a new one when the dashboard doesn't have it yet. */
  const [form, setForm] = useState<{ before: Chart; chart: Chart }>();
  const setOpen = (chart?: Chart) => setForm(chart && { before: chart, chart });
  const { busy, error: failure, run } = useRequest();
  const unsaved = (Object.keys(draft) as (keyof DashboardBody)[]).some((key) => JSON.stringify(draft[key]) !== JSON.stringify(dashboard[key]));
  const formChanged = !!form && JSON.stringify(form.chart) !== JSON.stringify(form.before);
  const { question, guarded, go } = useLeaveGuard(unsaved || formChanged);

  const change = (next: Partial<DashboardBody>) => setDraft((old) => ({ ...old, ...next }));
  const changeCharts = (next: (charts: Chart[]) => Chart[]) => setDraft((old) => ({ ...old, charts: next(old.charts) }));
  const move = (index: number, by: number) => changeCharts((charts) => {
    const moved = charts.filter((_, i) => i !== index);
    moved.splice(index + by, 0, charts[index]!);
    return moved;
  });
  const put = (chart: Chart) => {
    changeCharts((charts) => (charts.some((c) => c.id === chart.id) ? charts.map((c) => (c.id === chart.id ? chart : c)) : [...charts, chart]));
    setOpen(undefined);
  };
  const full = draft.charts.length >= MAX_CHARTS;

  return (
    <>
      <TextField label={t.name} value={draft.name} onChange={(e) => change({ name: e.target.value })} slotProps={{ htmlInput: { maxLength: 80 } }} />
      <PeriodPicker value={draft.period} onChange={(period) => period && change({ period })} />
      <FormControlLabel label={t.share} control={<Checkbox checked={draft.shared} onChange={(_, shared) => change({ shared })} />} />
      <Charts
        charts={draft.charts} period={draft.period}
        actions={(chart, index) => (
          <>
            <Button size="small" onClick={() => setOpen(chart)}>{t.change}</Button>
            <Button size="small" disabled={index === 0} onClick={() => move(index, -1)}>{t.moveUp}</Button>
            <Button size="small" disabled={index === draft.charts.length - 1} onClick={() => move(index, 1)}>{t.moveDown}</Button>
            <Button size="small" disabled={full} onClick={() => changeCharts((charts) => [...charts.slice(0, index + 1), { ...chart, id: nextId(charts) }, ...charts.slice(index + 1)])}>{t.copyChart}</Button>
            <Button size="small" color="error" onClick={() => changeCharts((charts) => charts.filter((c) => c.id !== chart.id))}>{t.removeChart}</Button>
          </>
        )}
      />
      <Button variant="outlined" disabled={full} onClick={() => setOpen(newChart(draft.charts))}>{full ? t.failures.too_many_charts : t.addChart}</Button>
      {failure && (
        <Alert
          severity="error"
          action={failure === 'dashboard_changed' && (
            <Button color="inherit" disabled={busy} onClick={() => void run(async () => { const copy = await dashboards.add(copyOf(draft)); go(`/dashboards?id=${copy.id}`); })}>{t.saveCopy}</Button>
          )}
        >
          {t.failures[failure]}
        </Alert>
      )}
      <Stack direction="row" spacing={1} sx={{ position: 'sticky', bottom: 0, py: 1, bgcolor: 'background.default', zIndex: 1 }}>
        <Button
          variant="contained" disabled={busy || !draft.name.trim() || !isValid(draft.period)}
          onClick={() => void run(async () => onSaved(await dashboards.save(dashboard.id, dashboard.version, draft)))}
        >{t.save}</Button>
        <Button disabled={busy} onClick={() => guarded(onCancel, unsaved)}>{t.cancel}</Button>
      </Stack>
      {form && (
        <ChartForm
          heading={draft.charts.some((c) => c.id === form.chart.id) ? t.changeChart : t.addChart} chart={form.chart} dashboardPeriod={draft.period}
          onChange={(chart) => setForm({ ...form, chart })} onDone={put} onClose={() => guarded(() => setOpen(undefined), formChanged, t.leaveChartText)}
        />
      )}
      {question}
    </>
  );
}
