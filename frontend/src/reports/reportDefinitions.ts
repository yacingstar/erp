/**
 * The four report definitions shown by ReportPage (Rapports > Ventes, Marges, Achats, Mouvements de stock). The
 * columns are those of the Excel export (backend ReportExports). In their own file (not in ReportScreens.tsx) so that
 * ReportScreens only exports components: React Fast Refresh needs that (oxlint react/only-export-components).
 */
import type { ReportColumn, ReportDefinition } from './ReportPage'
import type { AmountsRow, MarginRow, MoveRow } from './types'

const amounts: ReportColumn<AmountsRow>[] = [
  { key: 'documents', titleKey: 'reports.columns.documents', kind: 'integer', value: (r) => r.documents },
  { key: 'ht', titleKey: 'reports.columns.ht', kind: 'amount', value: (r) => r.ht },
  { key: 'tva', titleKey: 'reports.columns.tva', kind: 'amount', value: (r) => r.tva },
  { key: 'ttc', titleKey: 'reports.columns.ttc', kind: 'amount', value: (r) => r.ttc },
]

export const SALES_REPORT: ReportDefinition<AmountsRow> = {
  id: 'sales',
  titleKey: 'reports.sales.title',
  endpoint: '/reports/sales',
  dimensions: ['DAY', 'MONTH', 'CUSTOMER', 'PRODUCT', 'FAMILY', 'DEPOT', 'CREATED_BY', 'VALIDATED_BY'],
  defaultDimension: 'DAY',
  filters: ['depot', 'customer', 'family'],
  columns: () => amounts,
  noteKey: 'reports.sales.note',
}

export const MARGINS_REPORT: ReportDefinition<MarginRow> = {
  id: 'margins',
  titleKey: 'reports.margins.title',
  endpoint: '/reports/margins',
  dimensions: ['PRODUCT', 'FAMILY', 'CUSTOMER'],
  defaultDimension: 'PRODUCT',
  filters: ['depot', 'customer', 'family'],
  columns: () => [
    { key: 'salesHt', titleKey: 'reports.columns.salesHt', kind: 'amount', value: (r) => r.salesHt },
    { key: 'cost', titleKey: 'reports.columns.cost', kind: 'amount', value: (r) => r.cost },
    { key: 'margin', titleKey: 'reports.columns.margin', kind: 'amount', value: (r) => r.margin },
    { key: 'marginPct', titleKey: 'reports.columns.marginPct', kind: 'percent', value: (r) => r.marginPct },
  ],
  noteKey: 'reports.margins.note',
}

export const PURCHASES_REPORT: ReportDefinition<AmountsRow> = {
  id: 'purchases',
  titleKey: 'reports.purchases.title',
  endpoint: '/reports/purchases',
  dimensions: ['SUPPLIER', 'PRODUCT', 'DAY', 'MONTH'],
  defaultDimension: 'SUPPLIER',
  filters: ['depot', 'supplier'],
  columns: () => amounts,
  noteKey: 'reports.purchases.note',
}

export const STOCK_MOVES_REPORT: ReportDefinition<MoveRow> = {
  id: 'stock-moves',
  titleKey: 'reports.stockMoves.title',
  endpoint: '/reports/stock-moves',
  dimensions: ['PRODUCT', 'DEPOT', 'TYPE', 'DAY', 'MONTH'],
  defaultDimension: 'PRODUCT',
  filters: ['depot', 'moveType', 'family'],
  columns: ({ canSeeCost }) => [
    { key: 'moves', titleKey: 'reports.columns.moves', kind: 'integer', value: (r) => r.moves },
    { key: 'qtyIn', titleKey: 'reports.columns.qtyIn', kind: 'quantity', value: (r) => r.qtyIn, total: false },
    { key: 'qtyOut', titleKey: 'reports.columns.qtyOut', kind: 'quantity', value: (r) => r.qtyOut, total: false },
    { key: 'qtyNet', titleKey: 'reports.columns.qtyNet', kind: 'quantity', value: (r) => r.qtyNet, total: false },
    ...(canSeeCost
      ? ([
          { key: 'valueIn', titleKey: 'reports.columns.valueIn', kind: 'amount', value: (r) => r.valueIn },
          { key: 'valueOut', titleKey: 'reports.columns.valueOut', kind: 'amount', value: (r) => r.valueOut },
          { key: 'valueNet', titleKey: 'reports.columns.valueNet', kind: 'amount', value: (r) => r.valueNet },
        ] satisfies ReportColumn<MoveRow>[])
      : []),
  ],
  noteKey: 'reports.stockMoves.note',
}
