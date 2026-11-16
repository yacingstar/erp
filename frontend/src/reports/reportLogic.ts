/** Small pure helpers of the dashboard and the report screens (no React: easy to test). */
import dayjs from 'dayjs'
import { formatDecimal } from '../format/number'
import type { ReportFilters } from './api'

/** "+12,5 %" / "-3 %" between this month and the same days last year; null when last year had no sales. */
export function changeVersusLastYear(current: number, lastYear: number): string | null {
  if (lastYear === 0) return null
  const pct = ((current - lastYear) / Math.abs(lastYear)) * 100
  return `${pct > 0 ? '+' : ''}${formatDecimal(pct, 0, 1)} %`
}

/** The first and last day of the current month (the default period). */
export function currentMonth(): { from: string; to: string } {
  return { from: dayjs().startOf('month').format('YYYY-MM-DD'), to: dayjs().endOf('month').format('YYYY-MM-DD') }
}

/** The filters a report starts with: the URL ones, else this month and the default grouping. */
export function initialFilters(search: URLSearchParams, defaultDimension: string, dimensions: readonly string[]): ReportFilters {
  const month = currentMonth()
  const number = (name: string) => {
    const value = Number(search.get(name))
    return search.get(name) !== null && Number.isInteger(value) && value > 0 ? value : undefined
  }
  const groupBy = search.get('groupBy')
  return {
    from: search.get('from') ?? month.from,
    to: search.get('to') ?? month.to,
    groupBy: groupBy !== null && dimensions.includes(groupBy) ? groupBy : defaultDimension,
    depotId: number('depotId'),
    customerId: number('customerId'),
    supplierId: number('supplierId'),
    familyId: number('familyId'),
    moveType: search.get('moveType') ?? undefined,
  }
}
