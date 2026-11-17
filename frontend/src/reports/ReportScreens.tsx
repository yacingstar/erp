/**
 * Rapports > Ventes, Marges, Achats, Mouvements de stock: four definitions of the same screen (ReportPage), defined in
 * reportDefinitions.ts. Permissions (report 23): Ventes reports.sales; Marges reports.margins + masterdata.cost.view;
 * Achats purchases.view; Mouvements reports.stock (values only with masterdata.cost.view: the server sends null without
 * it, the columns are then not shown).
 */
import { ReportPage } from './ReportPage'
import { MARGINS_REPORT, PURCHASES_REPORT, SALES_REPORT, STOCK_MOVES_REPORT } from './reportDefinitions'

export function SalesReportPage() {
  return <ReportPage definition={SALES_REPORT} />
}

export function MarginsReportPage() {
  return <ReportPage definition={MARGINS_REPORT} />
}

export function PurchasesReportPage() {
  return <ReportPage definition={PURCHASES_REPORT} />
}

export function StockMovesReportPage() {
  return <ReportPage definition={STOCK_MOVES_REPORT} />
}
