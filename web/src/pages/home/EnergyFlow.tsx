import { Box, Card, CardContent, Typography } from '@mui/material';
import { dayAndTime } from '../../dates';
import { formatWatts } from '../../format';
import { texts } from '../../i18n';
import type { Spare, Status } from '../../live';
import { deviceCategories, type DeviceCategory, type SpareLevel } from '../../wire';

const HOUSE = { x: 50, y: 50 };
type Tone = 'success' | 'warning' | 'idle';
type Node = { category: DeviceCategory; icon: string; label: string; watts: number | null; words: [negative: string, positive: string]; producing?: 'positive' | 'negative'; extra?: string; x: number; y: number };

const background: Record<SpareLevel, 'success' | 'error' | undefined> = { excess: 'success', balanced: undefined, short: 'error' };

/**
 * Where power comes from and goes to right now. Only shows the devices this house has. The color behind it
 * tells whether there is solar power to spare; when the connection is `lost`, an old answer is no advice.
 */
export function EnergyFlow({ status, storingHeat, lost }: { status: Status | null; storingHeat: boolean; lost: boolean }) {
  const t = texts();
  if (!status) return <Card variant="outlined"><CardContent><Typography color="textSecondary">{t.waitingForData}</Typography></CardContent></Card>;

  const using: [string, string] = [t.using, t.using];
  const all: Record<DeviceCategory, Omit<Node, 'category'>> = {
    solar: { icon: '☀️', label: t.solar, watts: status.totalSolarW, words: [t.using, t.producing], producing: 'positive', x: 50, y: 14 },
    grid: { icon: '🔌', label: t.grid, watts: status.gridW, words: [t.exporting, t.importing], producing: 'negative', x: 16, y: 50 },
    battery: { icon: '🔋', label: t.battery, watts: status.batteryW, words: [t.discharging, t.batteryCharging], producing: 'negative', x: 84, y: 50,
      extra: status.batteryCharge === null ? undefined : `${status.batteryCharge}%` },
    charger: { icon: '🚗', label: t.charger, watts: status.chargerW, words: using, x: 28, y: 82 },
    heatpump: { icon: '♨️', label: t.heatPump, watts: status.heatpumpW, words: using, x: 72, y: 82, extra: storingHeat ? t.storingHeat : undefined },
  };
  const nodes: Node[] = deviceCategories.map((category) => ({ category, ...all[category] })).filter((node) => status.devices.some((d) => d.category === node.category));

  // What the whole house uses, charger and heat pump included. Unknown while a source is.
  const sources = nodes.filter((node) => ['solar', 'grid', 'battery'].includes(node.category));
  const house = sources.some((node) => node.watts === null) || !sources.length
    ? null
    : Math.max(0, (status.totalSolarW ?? 0) + (status.gridW ?? 0) - (status.batteryW ?? 0));

  const tone = ({ watts, producing }: Node): Tone =>
    !watts ? 'idle' : (watts > 0 ? 'positive' : 'negative') === producing ? 'success' : 'warning';

  const spare: Spare | null | undefined = lost && status.spare ? { type: 'unknown' } : status.spare;
  const level = spare?.type === 'known' ? spare.level : undefined;
  return (
    <Card
      variant="outlined" data-spare={level ?? spare?.type}
      sx={(theme) => {
        const { palette } = theme.vars!;
        const color = level && background[level];
        return {
          borderRadius: 4,
          ...(level && { bgcolor: color ? `color-mix(in srgb, ${palette[color].main} 22%, ${palette.background.paper})` : 'action.selected' }),
        };
      }}
    >
      <Box component="ul" aria-label={t.energy} sx={{ position: 'relative', height: 420, m: 0, p: 0, listStyle: 'none' }}>
        <Box component="svg" viewBox="0 0 100 100" preserveAspectRatio="none" aria-hidden sx={{ position: 'absolute', width: 1, height: 1 }}>
          {nodes.map((node) => (
            <Box
              component="line" key={node.category} x1={node.x} y1={node.y} x2={HOUSE.x} y2={HOUSE.y} vectorEffect="non-scaling-stroke"
              sx={{ strokeWidth: 3, stroke: (theme) => ({ success: theme.vars!.palette.success.main, warning: theme.vars!.palette.warning.main, idle: theme.vars!.palette.divider })[tone(node)] }}
            />
          ))}
        </Box>
        {nodes.map((node) => {
          const devices = status.devices.filter((d) => d.category === node.category);
          const offline = devices.filter((d) => d.health.type === 'offline');
          const allOffline = offline.length === devices.length;
          return (
            <Tile key={node.category} {...node}>
              {allOffline || node.watts === null
                ? <Typography color="error">{allOffline ? t.offline : '—'}</Typography>
                : <>
                    <Typography sx={{ fontWeight: 600 }}>{formatWatts(node.watts)}</Typography>
                    <Typography variant="caption" component="div" sx={{ color: tone(node) === 'idle' ? 'text.secondary' : `${tone(node)}.main` }}>
                      {node.watts === 0 ? t.idle : node.words[node.watts > 0 ? 1 : 0]}
                    </Typography>
                  </>}
              {node.extra && <Typography variant="caption" component="div">{node.extra}</Typography>}
              {!allOffline && offline.length > 0 && (
                <Typography variant="caption" component="div" color="error">{t.offline}: {offline.map((d) => d.name).join(', ')}</Typography>
              )}
            </Tile>
          );
        })}
        <Tile icon="🏠" label={t.house} {...HOUSE}>
          <Typography sx={{ fontWeight: 600 }}>{house === null ? '—' : formatWatts(house)}</Typography>
        </Tile>
      </Box>
      {spare && (
        <Typography sx={{ textAlign: 'center', pb: 1.5, px: 1 }}>
          {spare.type === 'known' ? t.spare[spare.level](formatWatts(spare.watts)) : t.spareUnknown}
        </Typography>
      )}
      {/* Always there, so that a screen reader notices when a warning appears in it. */}
      <Box role="status" sx={{ textAlign: 'center', px: 1 }}>
        {status.peak?.expectedW && !lost ? (
          <Typography component="span" sx={{ display: 'inline-block', mb: 1.5, px: 1.5, py: 0.75, bgcolor: 'background.paper', border: 1, borderColor: 'divider', borderRadius: 2, fontWeight: 600 }}>
            <span aria-hidden>⚠️ </span>{t.newPeak(formatWatts(status.peak.expectedW))}
          </Typography>
        ) : null}
      </Box>
      {status.peak && (
        <Typography variant="body2" sx={{ textAlign: 'center', pb: 1.5, px: 1 }}>
          {t.monthPeak(formatWatts(status.peak.monthW), status.peak.monthAt ? dayAndTime(status.peak.monthAt) : undefined)}
        </Typography>
      )}
    </Card>
  );
}

function Tile({ icon, label, x, y, children }: { icon: string; label: string; x: number; y: number; children: React.ReactNode }) {
  return (
    <Box
      component="li" aria-label={label}
      sx={{
        position: 'absolute', left: `${x}%`, top: `${y}%`, transform: 'translate(-50%, -50%)', width: { xs: 92, sm: 108 }, px: 0.5, py: 0.75,
        textAlign: 'center', bgcolor: 'background.paper', border: 1, borderColor: 'divider', borderRadius: 2, lineHeight: 1.3,
      }}
    >
      <Typography variant="caption" component="div" color="textSecondary"><span aria-hidden>{icon}</span> {label}</Typography>
      {children}
    </Box>
  );
}
