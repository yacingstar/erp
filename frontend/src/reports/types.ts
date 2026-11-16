/** JSON shapes of /api/dashboard and /api/reports (backend module "reports", report 23). Amounts are numbers. */

export interface SalesSummary {
  ht: number
  ttc: number
  documents: number
}

export interface DayAmount {
  day: string
  ht: number
}

export interface TopRow {
  id: number
  code: string
  label: string
  labelAr: string | null
  ht: number
  quantity: number | null
  unit: string | null
}

/** GET /api/dashboard: a tile is null when the user may not see it. */
export interface Dashboard {
  today: string
  sales: {
    today: SalesSummary
    month: SalesSummary
    sameMonthLastYear: SalesSummary
    monthFrom: string
    lastYearFrom: string
    lastYearTo: string
  } | null
  margin: { salesHt: number; cost: number; margin: number; marginPct: number | null } | null
  cash: { total: number; accounts: number } | null
  receivables: { total: number; overdue: number; customers: number } | null
  payablesDue: { amount: number; invoices: number } | null
  instrumentsDue: { receivedAmount: number; received: number; issuedAmount: number; issued: number } | null
  stock: { belowMinimum: number; expiringLots: { lots: number; firstExpiry: string | null } } | null
  salesPerDay: DayAmount[] | null
  topProducts: TopRow[] | null
  topCustomers: TopRow[] | null
}

/** One page of a report + the totals of every page. */
export interface ReportPage<R> {
  rows: R[]
  page: number
  size: number
  totalRows: number
  totalPages: number
  totals: R
}

/** Common part of a grouped report row: the group (key, code, name) and its quantity. */
export interface GroupRow {
  key: string | null
  code: string | null
  label: string | null
  labelAr: string | null
  quantity?: number | null
  unit?: string | null
}

export interface AmountsRow extends GroupRow {
  documents: number
  ht: number
  tva: number
  ttc: number
}

export interface MarginRow extends GroupRow {
  salesHt: number
  cost: number
  margin: number
  marginPct: number | null
}

export interface MoveRow extends GroupRow {
  moves: number
  qtyIn: number
  qtyOut: number
  qtyNet: number
  valueIn: number | null
  valueOut: number | null
  valueNet: number | null
}

export type ReportRow = AmountsRow | MarginRow | MoveRow

export interface CashJournalRow {
  rowType: 'MOVEMENT' | 'SESSION_OPEN' | 'SESSION_CLOSE' | 'TOTAL'
  at: string | null
  kind: string | null
  label: string | null
  paymentNumber: string | null
  partnerName: string | null
  amountIn: number | null
  amountOut: number | null
  balance: number | null
  sessionId: number | null
  openingAmount: number | null
  expectedAmount: number | null
  countedAmount: number | null
  difference: number | null
  adjustment: boolean
  reversal: boolean
}

export interface CashJournal {
  accountId: number
  accountCode: string
  accountName: string
  currency: string
  from: string
  to: string
  openingBalance: number
  page: ReportPage<CashJournalRow>
}

export interface VatRate {
  ratePct: number
  salesBase: number
  collected: number
  purchasesBase: number
  deductible: number
  balance: number
}

export interface VatSummary {
  from: string
  to: string
  companyRegime: 'NORMAL' | 'IFU'
  applies: boolean
  rates: VatRate[]
  collected: number
  deductible: number
  net: number
  stampDuty: number
  salesDocuments: number
}
