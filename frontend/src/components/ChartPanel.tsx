import { useEffect, useRef } from 'react';
import * as echarts from 'echarts';

const PALETTE = ['#4f46e5', '#0ea5e9', '#10b981', '#f59e0b', '#ec4899', '#8b5cf6', '#14b8a6', '#64748b'];

/** Renders the ECharts option returned by the backend's render_chart tool (the data comes from the real query result; the frontend never changes the numbers) */
export default function ChartPanel({ option, height = 360 }: { option: Record<string, unknown>; height?: number }) {
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (!ref.current) return;
    const chart = echarts.init(ref.current, undefined, { renderer: 'svg' });
    chart.setOption({
      color: PALETTE,
      textStyle: { fontFamily: 'Inter, PingFang SC, Microsoft YaHei, sans-serif' },
      grid: { left: 48, right: 24, top: 56, bottom: 48, containLabel: true },
      ...option,
    });
    const ro = new ResizeObserver(() => chart.resize());
    ro.observe(ref.current);
    return () => { ro.disconnect(); chart.dispose(); };
  }, [option]);
  return <div ref={ref} style={{ height }} className="w-full" />;
}
