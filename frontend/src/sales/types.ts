/**
 * JSON shapes of /api/sales (backend SalesDto.java, reports 17 / 18 / 19). Costs (`unitCost`, margins) are absent
 * without masterdata.cost.view. Amounts come as JSON numbers.
 */
import type { DocumentStatus } from '../documents/types'
import type { PaidStatus, Settlement } from '../payments/types'

export type { DocumentStatus }
export type SalesDocType = 'PROFORMA' | 'DELIVERY' | 'INVOICE' | 'CREDIT_NOTE'
export type PaymentMethod = 'CASH' | 'CHEQUE' | 'TRANSFER' | 'CARD' | 'TERM'
export type TaxRegime = 'NORMAL' | 'IFU'
export type DocumentLanguage = 'FR' | 'AR' | 'BILINGUAL'

export interface SalesListItem {
  id: number
  docType: SalesDocType
  status: DocumentStatus
  number?: string
  docDate: string
  dueDate?: string
  customerId: number
  customerName: string
  depotId: number
  movesStock: boolean
  counterSale: boolean
  paymentMethod?: PaymentMethod
  totalHt: number
  totalTtc: number
  createdAt: string
  /** validated invoices only (report 20) */
  paymentStatus?: PaidStatus
  remainingTtc?: number
}

export interface SalesTotals {
  globalDiscountPct: number
  subtotalHt: number
  globalDiscountAmount: number
  totalHt: number
  totalTva: number
  stampDuty: number
  totalTtc: number
}

export interface SalesTaxLine {
  ratePct: number
  baseHt: number
  tva: number
}

export interface SalesLine {
  id: number
  lineNo: number
  productId: number
  productCode: string
  description: string
  descriptionAr?: string
  packagingId?: number
  packagingName?: string
  lotId?: number
  lotNumber?: string
  expiryDate?: string
  quantity: number
  qtyBase: number
  baseUnitCode: string
  unitPriceHt: number
  discountPct: number
  taxRateId: number
  taxRatePct: number
  lineTotalHt: number
  /** per base unit; only with masterdata.cost.view */
  unitCost?: number
  sourceLineId?: number
  /** INVOICE lines: brought back by validated credit notes */
  returnedQtyBase?: number
}

export interface DocumentRef {
  id: number
  docType: SalesDocType
  status: DocumentStatus
  number?: string
}

/** The customer as copied on the document (snapshot). */
export interface SalesCustomer {
  id: number
  name: string
  address?: string
  wilaya?: string
  rc?: string
  nif?: string
  nis?: string
  ai?: string
  taxRegime: TaxRegime
  tvaExempt: boolean
}

export interface SalesDetail {
  id: number
  docType: SalesDocType
  status: DocumentStatus
  number?: string
  docDate: string
  dueDate?: string
  currency: string
  depotId: number
  depotCode: string
  customer: SalesCustomer
  /** OUR regime for this document (validation snapshot, or the current one on a draft) */
  companyTaxRegime: TaxRegime
  priceLevelId: number
  movesStock: boolean
  counterSale: boolean
  paymentMethod?: PaymentMethod
  totals: SalesTotals
  /** validated invoices only: credit notes, payments, remaining, UNPAID / PARTIAL / PAID */
  settlement?: Settlement
  taxes: SalesTaxLine[]
  /** INVOICE paid CASH: no stamp duty bracket applies (duty 0) */
  stampDutyNoBracket?: boolean
  lines: SalesLine[]
  sourceDocumentId?: number
  sourceDocumentType?: SalesDocType
  sourceDocumentNumber?: string
  /** INVOICE: the deliveries it bills */
  deliveries?: DocumentRef[]
  /** DELIVERY: the invoice that bills it */
  invoicedBy?: DocumentRef
  /** documents made from this one (proforma → BL / invoice, invoice → credit notes) */
  derived?: DocumentRef[]
  notes?: string
  validatedAt?: string
  cancelledAt?: string
  cancelReason?: string
  createdAt: string
  updatedAt: string
  /** optimistic locking (V22): sent back by the PUT; another value = 409 STALE_VERSION */
  version: number
}

export interface SalesLineRequest {
  productId?: number | null
  packagingId?: number | null
  lotId?: number | null
  quantity: number
  /** null = the customer's price level price (or the source line's) */
  unitPriceHt?: number | null
  discountPct?: number | null
  sourceLineId?: number | null
}

/** PUT = the whole draft, lines included. */
export interface SalesRequest {
  docType: SalesDocType
  customerId: number
  depotId?: number | null
  docDate?: string | null
  dueDate?: string | null
  globalDiscountPct?: number | null
  paymentMethod?: PaymentMethod | null
  sourceDocumentId?: number | null
  deliveryIds?: number[]
  returnsGoods?: boolean | null
  notes?: string | null
  lines: SalesLineRequest[]
}

/** The confirmations a validation (or a counter sale) may carry. */
export interface SalesConfirmations {
  acceptBelowCost?: boolean
  acceptCreditLimitOverride?: boolean
}

export interface CounterRequest extends SalesConfirmations {
  /** null = the COMPTOIR customer */
  customerId?: number | null
  depotId: number
  /** null = CASH */
  paymentMethod?: PaymentMethod | null
  globalDiscountPct?: number | null
  notes?: string | null
  lines: SalesLineRequest[]
  /** CARD / TRANSFER: the BANK / CCP account (null = the only one) */
  treasuryAccountId?: number | null
  /** CHEQUE: number and bank required */
  instrumentNumber?: string | null
  instrumentBank?: string | null
  instrumentDueDate?: string | null
  drawerName?: string | null
}

/** GET /sales/customers/{id}/exposure (report 19). */
export interface CustomerExposure {
  customerId: number
  customerCode: string
  customerName: string
  counterCustomer: boolean
  active: boolean
  priceLevelId: number
  priceLevelName: string | null
  paymentTermsDays: number
  taxRegime: TaxRegime
  tvaExempt: boolean
  openingBalance: number
  invoices: number
  creditNotes: number
  paymentsIn: number
  balance: number
  openDeliveries: number
  /** null = no limit */
  creditLimit: number | null
  /** creditLimit - balance - openDeliveries (negative = over); null without limit */
  available: number | null
}

/** GET /sales/settings: the company settings the sales screens need (readable without the settings permission). */
export interface SalesSettings {
  maxDiscountPct: number
  documentLanguage: DocumentLanguage
  taxRegime: TaxRegime
  stampDutyBrackets: { amountFrom: number; amountTo: number | null; ratePct: number; minAmount: number }[]
}

export interface MarginLine {
  lineNo: number
  productId: number
  productCode: string
  qtyBase: number
  netHt: number
  unitCost: number
  cost: number
  margin: number
  marginPct: number | null
}

/** GET /sales/documents/{id}/margin (sales.view + masterdata.cost.view). */
export interface SalesMargin {
  documentId: number
  lines: MarginLine[]
  netHt: number
  cost: number
  margin: number
  marginPct: number | null
  /** some line has no cost yet (draft, proforma): the current CMUP was used */
  estimated: boolean
}

// ---------- details of the confirmation errors (409) ----------

export interface BelowCostLine {
  lineNo?: number
  productId: number
  productCode: string
  netUnitPriceHt: number
  unitCost: number
  marginPerUnit: number
}

export interface CreditLimitDetails {
  customerId: number
  balance: number
  openDeliveries: number
  document: number
  exposure: number
  creditLimit: number
  excess: number
}
