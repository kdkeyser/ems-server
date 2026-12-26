import { Card, CardContent, Typography } from '@mui/material';
import { LineChart } from '@mui/x-charts/LineChart';
import type { PowerHistory, PowerPoint } from '../../api';
import { clock } from '../../dates';
import { formatWatts } from '../../format';
import { language, texts } from '../../i18n';
import { toDate } from '../../wire';
import { color, type Source } from './series';

type Line = { label: string; source: Source; value: (point: PowerPoint) => number | null; words?: [negative: string, positive: string] };

/** Power and battery level during one day. A gap means there were no readings. */
export function DayCharts({ power }: { power: PowerHistory }) {
  const t = texts();
  const all: Line[] = [
    { label: t.grid, source: 'grid', value: (p) => p.gridPower, words: [t.exporting, t.importing] },
    { label: t.heatPump, source: 'heatpump', value: (p) => p.heatpumpPower },
    { label: t.battery, source: 'battery', value: (p) => p.batteryPower, words: [t.discharging, t.batteryCharging] },
    { label: t.solar, source: 'solar', value: (p) => p.solarPower },
    { label: t.charger, source: 'charger', value: (p) => p.chargerPower },
  ];
  const lines = all.filter((line) => power.points.some((p) => line.value(p) !== null));
  const describe = (watts: number, words: Line['words']) => `${formatWatts(watts)}${words && watts !== 0 ? ` ${words[watts > 0 ? 1 : 0]}` : ''}`;
  const time = {
    scaleType: 'time' as const, data: power.points.map((p) => toDate(p.ts)),
    min: toDate(power.from), max: toDate(power.to),
    tickInterval: power.points.map((p) => toDate(p.ts)).filter((d) => /^(00|06|12|18):00$/.test(clock(d))),
    valueFormatter: clock,
  };
  const common = { skipAnimation: true, grid: { horizontal: true }, margin: { left: 0, right: 16, top: 12, bottom: 0 }, xAxis: [time] };
  return (
    <>
      {lines.length > 0 && (
        <Card variant="outlined">
          <CardContent>
            <Typography variant="subtitle1" component="h2">{t.power} (kW)</Typography>
            <Typography variant="caption" component="p" color="textSecondary">{t.powerHint}</Typography>
            <LineChart
              {...common} height={320}
              yAxis={[{ width: 44, valueFormatter: (kw: number) => kw.toLocaleString(language()) }]}
              series={lines.map((line) => ({
                label: line.label, color: color(line.source), showMark: false, curve: 'linear' as const,
                data: power.points.map((p) => { const watts = line.value(p); return watts === null ? null : watts / 1000; }),
                valueFormatter: (kw: number | null) => (kw === null ? '—' : describe(Math.round(kw * 1000), line.words)),
              }))}
            />
          </CardContent>
        </Card>
      )}
      {power.points.some((p) => p.batteryCharge !== null) && (
        <Card variant="outlined">
          <CardContent>
            <Typography variant="subtitle1" component="h2">{t.batteryLevel} (%)</Typography>
            <LineChart
              {...common} height={180} hideLegend
              yAxis={[{ width: 44, min: 0, max: 100 }]}
              series={[{
                label: t.batteryLevel, color: color('battery'), showMark: false, curve: 'linear' as const, data: power.points.map((p) => p.batteryCharge),
                valueFormatter: (percent: number | null) => (percent === null ? '—' : `${percent}%`),
              }]}
            />
          </CardContent>
        </Card>
      )}
    </>
  );
}
