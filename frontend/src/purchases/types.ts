/**
 * JSON shapes of /api/purchases (backend PurchaseDto.java, report 15). Costs (`unitCost`) are absent without
 * masterdata.cost.view. Amounts come as JSON numbers.
 */

import type { DocumentStatus } from '../documents/types'
import type { PaidStatus, Settlement } from '../payments/types'

export type { DocumentStatus }
export type PurchaseDocType = 'ORDER' | 'RECEIPT' | 'INVOICE' | 'CREDIT_NOTE'
export type ReceptionStatus = 'NOT_RECEIVED' | 'PARTIALLY_RECEIVED' | 'FULLY_RECEIVED' | 'CLOSED'
export type PaymentMethod = 'CASH' | 'CHEQUE' | 'TRANSFER' | 'CARD' | 'TERM'
export type AllocationMethod = 'VALUE' | 'QUANTITY'

/** GET /purchases/last-price: the price of the latest validated reception / invoice line (report 17). */
export interface LastPurchasePrice {
  /** false = never bought in this packaging: the other fields are absent */
  found: boolean
  productId: number
  packagingId?: number
  /** per packaging (or base unit), before discounts */
  unitPriceHt?: number
  discountPct?: number
  supplierId?: number
  supplierName?: string
  /** true = from the supplier asked for; false = another supplier (fallback) */
  sameSupplier: boolean
  documentId?: number
  docType?: PurchaseDocType
  number?: string
  docDate?: string
}

export interface PurchaseListItem {
  id: number
  docType: PurchaseDocType
  status: DocumentStatus
  number?: string
  docDate: string
  supplierId: number
  supplierName: string
  supplierInvoiceNumber?: string
  depotId: number
  movesStock: boolean
  totalHt: number
  totalTtc: number
  receptionStatus?: ReceptionStatus
  createdAt: string
  /** validated invoices only (report 20) */
  paymentStatus?: PaidStatus
  remainingTtc?: number
}

export interface PurchaseTotals {
  globalDiscountPct: number
  subtotalHt: number
  globalDiscountAmount: number
  totalHt: number
  totalTva: number
  stampDuty: number
  totalTtc: number
  landedCostTotal: number
}

export interface PurchaseTaxLine {
  ratePct: number
  baseHt: number
  tva: number
}

export interface PurchaseLine {
  id: number
  lineNo: number
  productId: number
  productCode: string
  description: string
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
  landedCostAmount: number
  /** per base unit, after validation; only with masterdata.cost.view */
  unitCost?: number
  sourceLineId?: number
  /** ORDER lines */
  receivedQtyBase?: number
  remainingQtyBase?: number
  /** INVOICE lines */
  returnedQtyBase?: number
}

export interface LandedCost {
  id: number
  description: string
  amountHt: number
  supplierId: number | null
  allocationMethod: AllocationMethod
}

export interface LandedCostRequest {
  description: string
  amountHt: number
  supplierId?: number | null
  allocationMethod: AllocationMethod
}

export interface DocumentRef {
  id: number
  docType: string
  status: DocumentStatus
  number?: string
}

export interface PurchaseDetail {
  id: number
  docType: PurchaseDocType
  status: DocumentStatus
  number?: string
  docDate: string
  dueDate?: string
  currency: string
  depotId: number
  depotCode: string
  supplier: { id: number; name: string; address?: string; wilaya?: string; rc?: string; nif?: string; nis?: string; ai?: string }
  companyTaxRegime: string
  supplierInvoiceNumber?: string
  supplierInvoiceDate?: string
  movesStock: boolean
  paymentMethod?: PaymentMethod
  totals: PurchaseTotals
  /** validated invoices only: credit notes, payments, remaining, UNPAID / PARTIAL / PAID */
  settlement?: Settlement
  taxes: PurchaseTaxLine[]
  lines: PurchaseLine[]
  landedCosts: LandedCost[]
  sourceDocumentId?: number
  sourceDocumentNumber?: string
  receipts?: DocumentRef[]
  invoicedBy?: DocumentRef
  receptionStatus?: ReceptionStatus
  notes?: string
  validatedAt?: string
  cancelledAt?: string
  cancelReason?: string
  createdAt: string
  updatedAt: string
  /** optimistic locking (V22): sent back by the PUT; another value = 409 STALE_VERSION */
  version: number
  /** ORDER: the remaining quantity was closed (« Soldée ») at this time, with this reason (V22) */
  closedAt?: string
  closeReason?: string
}

export interface PurchaseLineRequest {
  productId?: number | null
  packagingId?: number | null
  lotNumber?: string | null
  expiryDate?: string | null
  quantity: number
  unitPriceHt?: number | null
  discountPct?: number | null
  sourceLineId?: number | null
}

/** PUT = the whole draft, lines included. */
export interface PurchaseRequest {
  docType: PurchaseDocType
  supplierId: number
  depotId: number
  docDate?: string | null
  dueDate?: string | null
  globalDiscountPct?: number | null
  paymentMethod?: PaymentMethod | null
  supplierInvoiceNumber?: string | null
  supplierInvoiceDate?: string | null
  stampDuty?: number | null
  sourceDocumentId?: number | null
  receiptIds?: number[]
  returnsGoods?: boolean | null
  notes?: string | null
  lines: PurchaseLineRequest[]
}
