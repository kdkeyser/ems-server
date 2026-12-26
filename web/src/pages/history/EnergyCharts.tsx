import { Box, Card, CardContent, Table, TableBody, TableCell, TableContainer, TableHead, TableRow, Typography } from '@mui/material';
import { BarChart } from '@mui/x-charts/BarChart';
import { ChartsReferenceLine } from '@mui/x-charts/ChartsReferenceLine';
import type { EnergyBar } from '../../api';
import { barName } from '../../dates';
import { formatEnergy } from '../../format';
import { language, texts } from '../../i18n';
import type { HistoryPeriod } from '../../wire';
import { color, houseIsPartial, restWh, total, type Source } from './series';

type Part = {
  label: string; source: Source; value: (bar: EnergyBar) => number | null; down?: boolean;
  /** Whether the value of this bar is only the least it can be. */
  partial?: (bar: EnergyBar) => boolean;
};
type Chart = { title: string; parts: Part[] };

const lighter = (source: Source) => `color-mix(in srgb, ${color(source)} 45%, transparent)`;

/** Whether bars go up as well as down; the title then says what each means. */
const twoWay = (chart: Chart) => chart.parts.some((part) => part.down);

const charts = (): Chart[] => {
  const t = texts();
  return [
    { title: t.solarProduced, parts: [{ label: t.solar, source: 'solar', value: (b) => b.solarWh }] },
    { title: t.usage, parts: [
      { label: t.restOfHouse, source: 'house', value: restWh, partial: houseIsPartial },
      { label: t.charger, source: 'charger', value: (b) => b.chargerWh },
      { label: t.heatPump, source: 'heatpump', value: (b) => b.heatpumpWh },
    ] },
    { title: t.gridImportExport, parts: [
      { label: t.imported, source: 'grid', value: (b) => b.gridImportWh },
      { label: t.exported, source: 'grid', value: (b) => b.gridExportWh, down: true },
    ] },
    { title: t.batteryInOut, parts: [
      { label: t.charged, source: 'battery', value: (b) => b.batteryChargedWh },
      { label: t.discharged, source: 'battery', value: (b) => b.batteryDischargedWh, down: true },
    ] },
  ];
};

/** Energy per day or per month. Only shows the devices this house has readings of. */
export function EnergyCharts({ period, bars }: { period: HistoryPeriod; bars: EnergyBar[] }) {
  const t = texts();
  const shown = charts()
    .map((chart) => ({ ...chart, parts: chart.parts.filter((part) => total(bars, part.value) !== null) }))
    .filter((chart) => chart.parts.length > 0);
  const parts = shown.flatMap((chart) => chart.parts);
  const isPartial = (part: Part, bar: EnergyBar | undefined) => !!bar && !!part.partial?.(bar);
  const amount = (part: Part, bar: EnergyBar | undefined, wh: number) => (isPartial(part, bar) ? t.atLeast(formatEnergy(wh)) : formatEnergy(wh));
  return (
    <>
      {shown.map((chart) => (
        <Card key={chart.title} variant="outlined">
          <CardContent>
            <Typography variant="subtitle1" component="h2">{chart.title} (kWh)</Typography>
            <BarChart
              height={220} skipAnimation borderRadius={4} margin={{ left: 0, right: 8, top: 12, bottom: 0 }}
              grid={{ horizontal: true }}
              xAxis={[{
                scaleType: 'band', data: bars.map((bar) => bar.date), categoryGapRatio: 0.35, disableTicks: true, disableLine: twoWay(chart),
                valueFormatter: (date: string, { location }) => barName(period, date, location === 'tooltip'),
              }]}
              yAxis={[{ width: 44, min: 0, ...(twoWay(chart) && { min: undefined }), valueFormatter: (kwh: number) => Math.abs(kwh).toLocaleString(language()) }]}
              series={chart.parts.map((part) => ({
                label: part.label, color: color(part.source), stack: 'all', stackOffset: 'diverging' as const,
                colorGetter: ({ dataIndex }: { dataIndex: number }) => (isPartial(part, bars[dataIndex]) ? lighter(part.source) : color(part.source)),
                data: bars.map((bar) => { const wh = part.value(bar); return wh === null ? null : (part.down ? -wh : wh) / 1000; }),
                valueFormatter: (kwh: number | null, { dataIndex }: { dataIndex: number }) => (kwh === null ? '—' : amount(part, bars[dataIndex], Math.abs(kwh * 1000))),
              }))}
              hideLegend={chart.parts.length < 2 || twoWay(chart)}
            >
              {twoWay(chart) && <ChartsReferenceLine y={0} />}
            </BarChart>
            {chart.parts.some((part) => bars.some((bar) => isPartial(part, bar))) && (
              <Typography variant="caption" component="p" color="textSecondary">{t.lighterBars}</Typography>
            )}
          </CardContent>
        </Card>
      ))}
      <Box component="details">
        <Typography component="summary" sx={{ cursor: 'pointer' }}>{t.asTable}</Typography>
        <TableContainer>
          <Table size="small" sx={{ '& td, & th': { whiteSpace: 'nowrap' } }}>
            <TableHead><TableRow><TableCell />{parts.map((part) => <TableCell key={part.label} align="right">{part.label}</TableCell>)}</TableRow></TableHead>
            <TableBody>
              {bars.map((bar) => (
                <TableRow key={bar.date}>
                  <TableCell component="th" scope="row">{barName(period, bar.date, true)}</TableCell>
                  {parts.map((part) => {
                    const wh = part.value(bar);
                    return <TableCell key={part.label} align="right" sx={{ fontVariantNumeric: 'tabular-nums' }}>{wh === null ? '—' : amount(part, bar, wh)}</TableCell>;
                  })}
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </TableContainer>
      </Box>
    </>
  );
}
