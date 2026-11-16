import { cleanup, fireEvent, screen, waitFor } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { formatAmount, formatMoney } from '../format/number'
import { changeLanguage } from '../i18n'
import DashboardPage from '../pages/DashboardPage'
import { fakeBackend, renderRoutes, type FakeCall } from '../test/render'
import AccountingExportPage from './AccountingExportPage'
import { accountingUrl, exportUrl, reportParams } from './api'
import { dayLabel, salesChartConfig } from './chartConfig'
import { changeVersusLastYear, initialFilters } from './reportLogic'
import { SalesReportPage, StockMovesReportPage } from './ReportScreens'
import type { Dashboard, ReportPage } from './types'

// chart.js draws on a <canvas>, which jsdom cannot do: a fake Chart keeps the configuration it was given
const charts = vi.hoisted(() => [] as { canvas: HTMLCanvasElement; config: Record<string, unknown> }[])
vi.mock('chart.js', () => ({
  Chart: class {
    static register() {}
    constructor(canvas: HTMLCanvasElement, config: Record<string, unknown>) {
      charts.push({ canvas, config })
    }
    destroy() {}
  },
  BarController: {},
  BarElement: {},
  CategoryScale: {},
  LinearScale: {},
  Tooltip: {},
}))

afterEach(async () => {
  cleanup()
  vi.unstubAllGlobals()
  charts.length = 0
  await changeLanguage('fr')
})

const DASHBOARD: Dashboard = {
  today: '2026-11-16',
  sales: {
    today: { ht: 1600, ttc: 1784, documents: 3 },
    month: { ht: 12000, ttc: 14280, documents: 21 },
    sameMonthLastYear: { ht: 10000, ttc: 11900, documents: 17 },
    monthFrom: '2026-11-01',
    lastYearFrom: '2025-11-01',
    lastYearTo: '2025-11-16',
  },
  margin: { salesHt: 12000, cost: 7000, margin: 5000, marginPct: 41.67 },
  cash: { total: 84, accounts: 1 },
  receivables: { total: 1600, overdue: 100, customers: 2 },
  payablesDue: { amount: 71.4, invoices: 1 },
  instrumentsDue: { receivedAmount: 200, received: 1, issuedAmount: 0, issued: 0 },
  stock: { belowMinimum: 3, expiringLots: { lots: 1, firstExpiry: '2026-11-26' } },
  salesPerDay: Array.from({ length: 30 }, (_v, i) => ({ day: `2026-10-${String(18 + i).padStart(2, '0')}`, ht: i * 10 })),
  topProducts: [{ id: 1, code: 'A', label: 'Produit A', labelAr: 'منتج أ', ht: 1300, quantity: 13, unit: 'PCS' }],
  topCustomers: [{ id: 5, code: 'C1', label: 'Client C1', labelAr: null, ht: 1100, quantity: null, unit: null }],
}

/** Only what a user without treasury / payments / stock / cost permissions gets. */
const SALES_ONLY: Dashboard = {
  ...DASHBOARD,
  margin: null,
  cash: null,
  receivables: null,
  payablesDue: null,
  instrumentsDue: null,
  stock: null,
}

const tile = (id: string) => document.querySelector<HTMLAnchorElement>(`[data-tile="${id}"]`)

describe('report parameters and export URLs', () => {
  it('builds the query in a fixed order, without the empty filters', () => {
    expect(
      reportParams({ from: '2026-11-01', to: '2026-11-30', groupBy: 'PRODUCT', depotId: 7, customerId: undefined, familyId: 3 }, { page: 1, size: 50 }),
    ).toBe('from=2026-11-01&to=2026-11-30&groupBy=PRODUCT&depotId=7&familyId=3&page=1&size=50')
    expect(reportParams({ from: '2026-11-01', to: '2026-11-30', accountId: 9, moveType: '' })).toBe('from=2026-11-01&to=2026-11-30&accountId=9')
  })

  it('the Excel URL has the same filters, no paging, and the language', () => {
    expect(exportUrl('/reports/sales', { from: '2026-11-01', to: '2026-11-30', groupBy: 'CUSTOMER', customerId: 5 }, 'ar')).toBe(
      '/api/reports/sales.xlsx?from=2026-11-01&to=2026-11-30&groupBy=CUSTOMER&customerId=5&lang=ar',
    )
    expect(accountingUrl('payments-journal', { month: '2026-11', direction: 'IN', lang: 'fr' })).toBe(
      '/api/reports/accounting/payments-journal.xlsx?month=2026-11&direction=IN&lang=fr',
    )
    expect(accountingUrl('customers-annual', { year: 2026, lang: 'fr' })).toBe('/api/reports/accounting/customers-annual.xlsx?year=2026&lang=fr')
  })

  it('reads the first filters from the URL (dashboard links); an unknown grouping falls back to the default', () => {
    const filters = initialFilters(new URLSearchParams('groupBy=PRODUCT&from=2026-11-16&to=2026-11-16&depotId=7&familyId=x'), 'DAY', ['DAY', 'PRODUCT'])
    expect(filters).toMatchObject({ from: '2026-11-16', to: '2026-11-16', groupBy: 'PRODUCT', depotId: 7, familyId: undefined })
    expect(initialFilters(new URLSearchParams('groupBy=COLOR'), 'DAY', ['DAY']).groupBy).toBe('DAY')
  })

  it('compares with last year', () => {
    expect(changeVersusLastYear(12000, 10000)).toBe('+20 %')
    expect(changeVersusLastYear(9000, 10000)).toBe('-10 %')
    expect(changeVersusLastYear(100, 0)).toBeNull()
  })
})

describe('dashboard', () => {
  it('shows every tile the backend sent, each one opening its screen', async () => {
    fakeBackend((_m, url) => (url === '/api/dashboard' ? [200, DASHBOARD] : [404, { code: 'NOT_FOUND' }]))
    await renderRoutes({ '/app': <DashboardPage /> }, '/app', {
      permissions: ['sales.view', 'reports.sales', 'reports.margins', 'masterdata.cost.view', 'treasury.view',
        'payments.view', 'reports.finance', 'stock.view'],
    })
    await waitFor(() => expect(tile('sales-today')).not.toBeNull())
    for (const id of ['sales-today', 'sales-month', 'sales-last-year', 'margin', 'cash', 'receivables', 'payables', 'instruments', 'below-min', 'expiring']) {
      expect(tile(id), id).not.toBeNull()
    }
    expect(document.querySelector('[data-value="sales-today"]')?.textContent).toBe(formatMoney(1600))
    expect(tile('sales-month')?.textContent).toContain('+20 %')
    expect(tile('sales-today')?.getAttribute('href')).toBe('/app/reports/sales?groupBy=DAY&from=2026-11-16&to=2026-11-16')
    expect(tile('margin')?.getAttribute('href')).toBe('/app/reports/margins?from=2026-11-01&to=2026-11-16')
    expect(tile('cash')?.getAttribute('href')).toBe('/app/payments/cash')
    expect(tile('receivables')?.getAttribute('href')).toBe('/app/payments/receivables')
    expect(tile('receivables')?.textContent).toContain(formatMoney(100))
    expect(tile('below-min')?.getAttribute('href')).toBe('/app/stock/levels?belowMin=1')
    expect(tile('instruments')?.getAttribute('href')).toBe('/app/payments/instruments')
    expect(document.querySelector('[data-top="top-products"]')?.textContent).toContain('Produit A')
    expect(document.querySelector('[data-top="top-customers"]')?.textContent).toContain(formatMoney(1100))
  })

  it('a tile the backend left out (no permission) is not shown; links fall back to the screens the user has', async () => {
    fakeBackend((_m, url) => (url === '/api/dashboard' ? [200, SALES_ONLY] : [404, { code: 'NOT_FOUND' }]))
    await renderRoutes({ '/app': <DashboardPage /> }, '/app', { permissions: ['sales.view'] })
    await waitFor(() => expect(tile('sales-today')).not.toBeNull())
    for (const id of ['margin', 'cash', 'receivables', 'payables', 'instruments', 'below-min', 'expiring']) {
      expect(tile(id), id).toBeNull()
    }
    // sales.view without reports.sales: the tile opens the invoices list, the tables have no report link
    expect(tile('sales-today')?.getAttribute('href')).toBe('/app/sales/invoices')
    expect(screen.queryByText('Voir le rapport')).toBeNull()
  })

  it('without any tile it says so', async () => {
    const none: Dashboard = { ...SALES_ONLY, sales: null, salesPerDay: null, topProducts: null, topCustomers: null }
    fakeBackend((_m, url) => (url === '/api/dashboard' ? [200, none] : [404, { code: 'NOT_FOUND' }]))
    await renderRoutes({ '/app': <DashboardPage /> }, '/app', { permissions: ['masterdata.view'] })
    expect(await screen.findByText(/votre rôle ne donne accès à aucun chiffre/)).toBeTruthy()
    expect(document.querySelector('[data-testid="sales-chart"]')).toBeNull()
  })

  it('the chart (lazy chunk) is drawn right to left in Arabic, left to right in French', async () => {
    fakeBackend((_m, url) => (url === '/api/dashboard' ? [200, DASHBOARD] : [404, { code: 'NOT_FOUND' }]))
    await renderRoutes({ '/app': <DashboardPage /> }, '/app', { permissions: ['sales.view'], language: 'ar' })
    await waitFor(() => expect(charts).toHaveLength(1))
    const { canvas, config } = charts[0]!
    const options = config.options as {
      scales: { x: { reverse: boolean }; y: { position: string } }
      plugins: { tooltip: { rtl: boolean; textDirection: string; callbacks: { label: (i: unknown) => string } } }
    }
    expect(options.scales.x.reverse).toBe(true)
    expect(options.scales.y.position).toBe('right')
    expect(options.plugins.tooltip.rtl).toBe(true)
    expect(options.plugins.tooltip.textDirection).toBe('rtl')
    expect(canvas.closest('[dir]')?.getAttribute('dir')).toBe('rtl')
    expect(options.plugins.tooltip.callbacks.label({ parsed: { y: 1234.5 } })).toContain(formatAmount(1234.5))
    expect((config.data as { labels: string[] }).labels[0]).toBe('18/10')
    // the Arabic product name in the top 5
    expect(document.querySelector('[data-top="top-products"]')?.textContent).toContain('منتج أ')

    const fr = salesChartConfig(DASHBOARD.salesPerDay!, { rtl: false, label: 'Ventes HT', currencySymbol: 'DA', color: '#1677ff' })
    expect(fr.options.scales.x.reverse).toBe(false)
    expect(fr.options.scales.y.position).toBe('left')
    expect(dayLabel('2026-11-05')).toBe('05/11')
  })
})

const SALES_PAGE: ReportPage<unknown> = {
  rows: [
    { key: '1', code: 'A', label: 'Produit A', labelAr: null, quantity: 13, unit: 'PCS', documents: 3, ht: 1300, tva: 152, ttc: 1452 },
    { key: '2', code: 'B', label: 'Produit B', labelAr: null, quantity: 6, unit: 'PCS', documents: 2, ht: 300, tva: 27, ttc: 327 },
  ],
  page: 0,
  size: 50,
  totalRows: 2,
  totalPages: 1,
  totals: { key: null, code: null, label: null, labelAr: null, quantity: null, unit: null, documents: 4, ht: 1600, tva: 179, ttc: 1779 },
}

const getCalls = (calls: FakeCall[], prefix: string) => calls.filter((c) => c.method === 'GET' && c.url.startsWith(prefix))

async function pick(label: string, option: string) {
  fireEvent.mouseDown(screen.getByLabelText(label))
  await waitFor(() => expect([...document.querySelectorAll('.ant-select-item-option')].some((o) => o.textContent === option)).toBe(true))
  fireEvent.click([...document.querySelectorAll<HTMLElement>('.ant-select-item-option')].find((o) => o.textContent === option)!)
}

describe('report screens', () => {
  it('Ventes: the filters of the URL and of the bar build the request; totals row; Excel button with the same filters', async () => {
    const calls = fakeBackend((_m, url) => {
      if (url.startsWith('/api/reports/sales?')) return [200, SALES_PAGE]
      if (url.startsWith('/api/masterdata/customers')) return [200, { items: [], page: 0, size: 20, totalItems: 0, totalPages: 0 }]
      return [200, []] // the family tree
    })
    await renderRoutes({ '/app/reports/sales': <SalesReportPage /> }, '/app/reports/sales?groupBy=PRODUCT&from=2026-11-01&to=2026-11-16&depotId=7', {
      permissions: ['reports.sales', 'masterdata.view'],
    })
    expect(await screen.findByText('Produit A')).toBeTruthy()
    expect(getCalls(calls, '/api/reports/sales')[0]?.url).toBe(
      '/api/reports/sales?from=2026-11-01&to=2026-11-16&groupBy=PRODUCT&depotId=7&page=0&size=50',
    )
    expect(document.querySelector('[data-total="ht"]')?.textContent).toBe(formatAmount(1600))
    expect(document.querySelector('[data-total="ttc"]')?.textContent).toBe(formatAmount(1779))
    expect(screen.getByText('13 PCS')).toBeTruthy()
    const button = document.querySelector<HTMLAnchorElement>('[data-export="sales"]')!
    expect(button.getAttribute('href')).toBe('/api/reports/sales.xlsx?from=2026-11-01&to=2026-11-16&groupBy=PRODUCT&depotId=7&lang=fr')

    await pick('Regrouper par', 'Par Client')
    await waitFor(() => expect(getCalls(calls, '/api/reports/sales').at(-1)?.url).toContain('groupBy=CUSTOMER'))
    expect(button.getAttribute('href')).toContain('groupBy=CUSTOMER')
  })

  it('Mouvements de stock: the value columns only with masterdata.cost.view', async () => {
    const page: ReportPage<unknown> = {
      rows: [{ key: 'SALE_OUT', code: null, label: 'SALE_OUT', labelAr: null, unit: null, moves: 4, qtyIn: 0, qtyOut: 21, qtyNet: -21, valueIn: null, valueOut: null, valueNet: null }],
      page: 0, size: 50, totalRows: 1, totalPages: 1,
      totals: { key: 'total', code: null, label: null, labelAr: null, unit: null, moves: 4, qtyIn: 0, qtyOut: 21, qtyNet: -21, valueIn: null, valueOut: null, valueNet: null },
    }
    fakeBackend((_m, url) => (url.startsWith('/api/reports/stock-moves?') ? [200, page] : [200, []]))
    await renderRoutes({ '/r': <StockMovesReportPage /> }, '/r?groupBy=TYPE', { permissions: ['reports.stock'] })
    expect(await screen.findByText('Sortie vente')).toBeTruthy()
    expect(screen.queryByText('Valeur entrée')).toBeNull()
    expect(screen.getAllByText('Qté sortie').length).toBeGreaterThan(0)
  })

  it('Export comptable: one link per file with the month and the language; IFU: TVA does not apply', async () => {
    fakeBackend((_m, url) =>
      url.startsWith('/api/reports/accounting/vat')
        ? [200, { from: '2026-11-01', to: '2026-11-30', companyRegime: 'IFU', applies: false, rates: [], collected: 0, deductible: 0, net: 0, stampDuty: 0, salesDocuments: 0 }]
        : [404, { code: 'NOT_FOUND' }],
    )
    await renderRoutes({ '/a': <AccountingExportPage /> }, '/a', { permissions: ['reports.accounting_export'], language: 'ar' })
    expect(await screen.findByText(/الضريبة الجزافية الوحيدة/)).toBeTruthy()
    const href = (id: string) => document.querySelector(`[data-export="${id}"]`)?.getAttribute('href') ?? ''
    expect(href('sales-journal')).toMatch(/^\/api\/reports\/accounting\/sales-journal\.xlsx\?month=\d{4}-\d{2}&lang=ar$/)
    expect(href('purchase-journal')).toContain('purchase-journal.xlsx?month=')
    expect(href('vat')).toContain('/vat.xlsx?month=')
    expect(href('payments-journal')).toContain('payments-journal.xlsx?month=')
    expect(href('customers-annual')).toMatch(/customers-annual\.xlsx\?year=\d{4}&lang=ar$/)
  })
})
