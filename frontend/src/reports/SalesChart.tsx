/**
 * The dashboard's bar chart, drawn by Chart.js (4.6.1, MIT). This file is the ONLY one that imports chart.js, and
 * the dashboard loads it with React.lazy: the library is a separate chunk downloaded the first time the chart is
 * shown, never in the main bundle. Only the pieces a bar chart needs are registered (tree-shaking keeps the rest out).
 */
import { BarController, BarElement, CategoryScale, Chart, LinearScale, Tooltip, type ChartConfiguration } from 'chart.js'
import { useEffect, useRef } from 'react'
import { salesChartConfig, type SalesChartOptions } from './chartConfig'
import type { DayAmount } from './types'

Chart.register(BarController, BarElement, CategoryScale, LinearScale, Tooltip)

export default function SalesChart({ days, ...options }: { days: DayAmount[] } & SalesChartOptions) {
  const canvas = useRef<HTMLCanvasElement>(null)
  const { rtl, label, currencySymbol, color } = options

  useEffect(() => {
    if (canvas.current === null) return undefined
    const config = salesChartConfig(days, { rtl, label, currencySymbol, color }) as unknown as ChartConfiguration<'bar'>
    const chart = new Chart(canvas.current, config)
    return () => chart.destroy()
  }, [days, rtl, label, currencySymbol, color])

  return (
    <div style={{ position: 'relative', height: 260 }} dir={rtl ? 'rtl' : 'ltr'}>
      <canvas ref={canvas} role="img" aria-label={label} data-testid="sales-chart" />
    </div>
  )
}
