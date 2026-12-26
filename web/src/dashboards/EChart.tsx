import { Box } from '@mui/material';
import type { EChartsOption } from 'echarts';
import { BarChart, HeatmapChart, LineChart } from 'echarts/charts';
import { GridComponent, LegendScrollComponent, TooltipComponent, VisualMapContinuousComponent } from 'echarts/components';
import { init, use, type EChartsType } from 'echarts/core';
import { CanvasRenderer } from 'echarts/renderers';
import { useEffect, useRef } from 'react';

use([BarChart, HeatmapChart, LineChart, GridComponent, LegendScrollComponent, TooltipComponent, VisualMapContinuousComponent, CanvasRenderer]);

/** The only place that touches ECharts itself. Follows its box when a phone is turned or a window resized. */
export function EChart({ option, label, height = 280 }: { option: EChartsOption; label: string; height?: number }) {
  const box = useRef<HTMLDivElement>(null);
  const chart = useRef<EChartsType>(null);
  useEffect(() => {
    const created = init(box.current);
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
  return <Box ref={box} role="img" aria-label={label} sx={{ height, width: 1 }} />;
}
