/**
 * The configuration of the dashboard chart (sales HT per day, last 30 days), as a plain object: no chart.js import
 * here, so it is cheap to test and the library stays in its own lazy chunk (SalesChart.tsx).
 *
 * Right to left (Arabic): the time axis runs from right to left (the newest day on the left, the way an Arabic reader
 * reads), the amount axis stands on the right, tooltips are written right to left. Numbers keep the app's format
 * (format/number.ts: "1 234,56", Latin digits in both languages).
 */
import { formatAmount, formatDecimal } from '../format/number'
import i18n from '../i18n'
import type { DayAmount } from './types'

export interface SalesChartOptions {
  rtl: boolean
  /** legend / tooltip label of the bars, e.g. "Ventes HT" */
  label: string
  currencySymbol: string
  color: string
}

/** "2026-11-05" → "05/11" */
export function dayLabel(day: string): string {
  return `${day.slice(8, 10)}/${day.slice(5, 7)}`
}

export function salesChartConfig(days: readonly DayAmount[], options: SalesChartOptions) {
  return {
    type: 'bar' as const,
    data: {
      labels: days.map((d) => dayLabel(d.day)),
      datasets: [
        {
          label: options.label,
          data: days.map((d) => d.ht),
          backgroundColor: options.color,
          borderRadius: 3,
          maxBarThickness: 18,
        },
      ],
    },
    options: {
      responsive: true,
      maintainAspectRatio: false,
      animation: false as const,
      locale: options.rtl ? 'ar-DZ' : 'fr-DZ',
      scales: {
        x: { reverse: options.rtl, grid: { display: false }, ticks: { maxRotation: 0, autoSkipPadding: 8 } },
        y: {
          position: options.rtl ? ('right' as const) : ('left' as const),
          beginAtZero: true,
          ticks: { callback: (value: number | string) => formatDecimal(value, 0, 0) },
        },
      },
      plugins: {
        legend: { display: false, rtl: options.rtl, textDirection: options.rtl ? 'rtl' : 'ltr' },
        tooltip: {
          rtl: options.rtl,
          textDirection: options.rtl ? 'rtl' : 'ltr',
          callbacks: {
            label: (item: { parsed: { y: number | null } }) =>
              `${options.label}${i18n.t('common.colon')}${formatAmount(item.parsed.y ?? 0)} ${options.currencySymbol}`,
          },
        },
      },
    },
  }
}
