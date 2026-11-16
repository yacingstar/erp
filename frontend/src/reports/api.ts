/**
 * Calls of the dashboard and the report screens (backend: reports module, report 23), and the URLs of the Excel
 * exports. An export is a plain GET opened by the browser (the session cookie is sent, a GET needs no CSRF token):
 * the server answers an .xlsx attachment, the browser saves it.
 */
import { api } from '../api/client'
import type { Language } from '../i18n'
import type { CashJournal, Dashboard, ReportPage, ReportRow, VatSummary } from './types'

export const REPORTS_KEY = ['reports'] as const
export const DASHBOARD_KEY = ['dashboard'] as const

/** What the filter bar of a report screen holds. Empty values are not sent. */
export interface ReportFilters {
  from: string
  to: string
  groupBy?: string
  depotId?: number
  customerId?: number
  supplierId?: number
  familyId?: number
  moveType?: string
  accountId?: number
}

/**
 * The query string of a report (without "?"), parameters in a fixed order: from, to, groupBy, the filters, then
 * page / size (screen) or lang (Excel).
 */
export function reportParams(
  filters: ReportFilters,
  extra: { page?: number; size?: number; lang?: Language } = {},
): string {
  const params = new URLSearchParams()
  const values: [string, string | number | undefined][] = [
    ['from', filters.from],
    ['to', filters.to],
    ['groupBy', filters.groupBy],
    ['accountId', filters.accountId],
    ['depotId', filters.depotId],
    ['customerId', filters.customerId],
    ['supplierId', filters.supplierId],
    ['familyId', filters.familyId],
    ['moveType', filters.moveType],
    ['page', extra.page],
    ['size', extra.size],
    ['lang', extra.lang],
  ]
  for (const [name, value] of values) {
    if (value !== undefined && value !== null && value !== '') params.set(name, String(value))
  }
  return params.toString()
}

/** The URL of the Excel twin of a report: same filters, every row, headers in `lang`. */
export function exportUrl(endpoint: string, filters: ReportFilters, lang: Language): string {
  return `/api${endpoint}.xlsx?${reportParams(filters, { lang })}`
}

/** Accountant exports: a month (yyyy-MM) or a year. */
export function accountingUrl(
  file: 'sales-journal' | 'purchase-journal' | 'payments-journal' | 'vat' | 'customers-annual',
  params: { month?: string; year?: number; direction?: string; lang: Language },
): string {
  const query = new URLSearchParams()
  if (params.month !== undefined) query.set('month', params.month)
  if (params.year !== undefined) query.set('year', String(params.year))
  if (params.direction !== undefined && params.direction !== '') query.set('direction', params.direction)
  query.set('lang', params.lang)
  return `/api/reports/accounting/${file}.xlsx?${query.toString()}`
}

export const reportsApi = {
  dashboard: (signal?: AbortSignal) => api.get<Dashboard>('/dashboard', { signal }),
  page: <R extends ReportRow>(endpoint: string, query: string, signal?: AbortSignal) =>
    api.get<ReportPage<R>>(`${endpoint}?${query}`, { signal }),
  cashJournal: (query: string, signal?: AbortSignal) => api.get<CashJournal>(`/reports/cash-journal?${query}`, { signal }),
  /** the cash boxes of the select: readable with reports.finance alone (no treasury.view needed) */
  cashJournalAccounts: (signal?: AbortSignal) =>
    api.get<{ id: number; code: string; name: string; active: boolean }[]>('/reports/cash-journal/accounts', { signal }),
  vat: (month: string, signal?: AbortSignal) => api.get<VatSummary>(`/reports/accounting/vat?month=${month}`, { signal }),
}
