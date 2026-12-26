import { Box } from '@mui/material';
import type { EChartsOption } from 'echarts';
import { BarChart, HeatmapChart, LineChart } from 'echarts/charts';
import { GridComponent, LegendScrollComponent, TooltipComponent, VisualMapContinuousComponent } from 'echarts/components';
import { init, use, type EChartsType } from 'echarts/core';
import { CanvasRenderer } from 'echarts/renderers';
import { useEffect, useRef, useState, type PointerEvent } from 'react';

use([BarChart, HeatmapChart, LineChart, GridComponent, LegendScrollComponent, TooltipComponent, VisualMapContinuousComponent, CanvasRenderer]);

/** Less than this is a click, or an unsteady finger. */
const DRAG_PX = 8;

type Props = {
  option: EChartsOption;
  label: string;
  height?: number;
  /** How many steps the horizontal axis has. */
  steps?: number;
  /** Called with the first and last step someone drags across. Without it, dragging does nothing. */
  onSelect?: (first: number, last: number) => void;
};

/** The only place that touches ECharts itself. Follows its box when a phone is turned or a window resized. */
export function EChart({ option, label, height = 280, steps = 0, onSelect }: Props) {
  const box = useRef<HTMLDivElement>(null);
  /** For ECharts alone, which empties it. */
  const canvas = useRef<HTMLDivElement>(null);
  const chart = useRef<EChartsType>(null);
  /** Where a drag began and is now, in pixels from the left. */
  const [drag, setDrag] = useState<{ from: number; to: number }>();
  useEffect(() => {
    const created = init(canvas.current);
    chart.current = created;
    const resizing = new ResizeObserver(() => created.resize());
    resizing.observe(box.current!);
    return () => {
      resizing.disconnect();
      created.dispose();
    };
  }, []);
  useEffect(() => {
    // Everything is replaced, except what was switched off by clicking in the legend.
    const [legend] = (chart.current?.getOption()?.legend ?? []) as { selected?: Record<string, boolean> }[];
    const kept = legend?.selected && option.legend ? { ...option, legend: { ...option.legend, selected: legend.selected } } : option;
    chart.current?.setOption(kept, { notMerge: true });
  }, [option]);

  const axis = { xAxisIndex: 0 };
  const stepAt = (x: number) => Math.min(steps - 1, Math.max(0, Math.round(chart.current!.convertFromPixel(axis, x))));
  const pointAt = (e: PointerEvent) => {
    const { left, top } = box.current!.getBoundingClientRect();
    return [e.clientX - left, e.clientY - top] as const;
  };
  const isDrag = drag && Math.abs(drag.to - drag.from) >= DRAG_PX;

  const start = (e: PointerEvent) => {
    const [x, y] = pointAt(e);
    if (!onSelect || !steps || !e.isPrimary || e.button !== 0 || !chart.current!.containPixel({ gridIndex: 0 }, [x, y])) return;
    // So that letting go beside the chart is noticed too.
    box.current!.setPointerCapture?.(e.pointerId);
    setDrag({ from: x, to: x });
  };
  const end = () => {
    setDrag(undefined);
    if (!drag || !isDrag) return;
    const [first, last] = [stepAt(drag.from), stepAt(drag.to)].sort((a, b) => a - b);
    onSelect?.(first!, last!);
  };

  /** The whole steps that would be selected. A bar takes the width of its step, a point of a line none. */
  const shade = () => {
    const middle = (step: number) => chart.current!.convertToPixel(axis, step);
    const half = (option.xAxis as { boundaryGap?: boolean }).boundaryGap ? Math.abs(steps > 1 ? middle(1) - middle(0) : middle(0)) / 2 : 1;
    const [first, last] = [stepAt(drag!.from), stepAt(drag!.to)].map(middle).sort((a, b) => a - b);
    return { left: first! - half, width: last! - first! + 2 * half };
  };
  return (
    <Box
      ref={box} role="img" aria-label={label}
      onPointerDown={start} onPointerUp={end} onPointerCancel={() => setDrag(undefined)}
      onPointerMove={(e) => drag && setDrag({ ...drag, to: pointAt(e)[0] })}
      // With a finger, sideways is for selecting; up and down still scrolls the page.
      sx={{ height, width: 1, position: 'relative', ...(onSelect && { touchAction: 'pan-y pinch-zoom', userSelect: 'none' }) }}
    >
      <Box ref={canvas} sx={{ height: 1, width: 1 }} />
      {isDrag && <Box data-testid="selection" style={shade()} sx={{ position: 'absolute', top: 0, bottom: 0, zIndex: 1, bgcolor: 'primary.main', opacity: 0.2, pointerEvents: 'none' }} />}
    </Box>
  );
}
