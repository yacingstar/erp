/**
 * Small pure helpers of the payments screens (kept out of the page files: a page file exports only its component).
 */
import type { PrintLanguage } from '../documents/print'
import { kindsFor } from './accountOptions'
import { partnerPath } from './api'
import { isInstrumentMethod, type Direction, type PartnerType, type PaymentDetail, type PaymentMethodCode, type PaymentRequest } from './types'

/** The header fields of the form (names = the request's, so the server's field errors land on them). */
export interface PaymentHeader {
  customerId?: number
  supplierId?: number
  paymentDate: string | null
  method: PaymentMethodCode
  amount: number | null
  treasuryAccountId?: number | null
  instrumentNumber?: string | null
  instrumentBank?: string | null
  instrumentDueDate?: string | null
  drawerName?: string | null
  notes?: string | null
}

export function headerOf(detail: PaymentDetail): PaymentHeader {
  return {
    customerId: detail.partner.type === 'CUSTOMER' ? detail.partner.id : undefined,
    supplierId: detail.partner.type === 'SUPPLIER' ? detail.partner.id : undefined,
    paymentDate: detail.paymentDate,
    method: detail.method,
    amount: detail.amount,
    treasuryAccountId: detail.treasuryAccount?.id ?? null,
    instrumentNumber: detail.instrument?.number ?? null,
    instrumentBank: detail.instrument?.bank ?? null,
    instrumentDueDate: detail.instrument?.dueDate ?? null,
    drawerName: detail.instrument?.drawerName ?? null,
    notes: detail.notes ?? null,
  }
}

/**
 * @param partnerType CUSTOMER or SUPPLIER: a payment IN of a customer / OUT of a supplier, or a refund (the other
 *                    direction, prompt 24)
 */
export function toPaymentRequest(
  direction: Direction,
  h: PaymentHeader,
  allocations: PaymentRequest['allocations'],
  partnerType: PartnerType = direction === 'IN' ? 'CUSTOMER' : 'SUPPLIER',
): PaymentRequest {
  const instrument = isInstrumentMethod(h.method)
  return {
    direction,
    customerId: partnerType === 'CUSTOMER' ? (h.customerId ?? null) : null,
    supplierId: partnerType === 'SUPPLIER' ? (h.supplierId ?? null) : null,
    paymentDate: h.paymentDate,
    method: h.method,
    amount: h.amount ?? 0,
    treasuryAccountId: kindsFor(h.method, direction).length === 0 ? null : (h.treasuryAccountId ?? null),
    instrumentNumber: instrument ? (h.instrumentNumber ?? null) : null,
    instrumentBank: instrument ? (h.instrumentBank ?? null) : null,
    instrumentDueDate: instrument ? (h.instrumentDueDate ?? null) : null,
    drawerName: instrument ? (h.drawerName ?? null) : null,
    notes: h.notes ?? null,
    allocations,
  }
}

/** `from` / `to` (yyyy-MM-dd) as query parameters; null = not sent. */
export function rangeQuery(from: string | null, to: string | null): string {
  const params = new URLSearchParams()
  if (from !== null) params.set('from', from)
  if (to !== null) params.set('to', to)
  return params.toString()
}

export function statementPdfUrl(partnerType: PartnerType, partnerId: number, language: PrintLanguage, from: string | null, to: string | null): string {
  const range = rangeQuery(from, to)
  return `/api/payments/statements/${partnerPath(partnerType)}/${partnerId}/pdf?lang=${language.toLowerCase()}${range === '' ? '' : `&${range}`}`
}

export type PortfolioTab = 'IN_HAND' | 'DEPOSITED' | 'CLEARED' | 'BOUNCED' | 'DUE_SOON'

export const DUE_SOON_DAYS = 10

/** The query of each tab (GET /payments/instruments). */
export function portfolioQuery(tab: PortfolioTab): string {
  const params = new URLSearchParams()
  if (tab === 'DUE_SOON') params.set('dueWithinDays', String(DUE_SOON_DAYS))
  else params.set('instrumentStatus', tab)
  params.set('page', '0')
  params.set('size', '200')
  return params.toString()
}

export const AGING_BUCKETS = ['notDue', 'days0to30', 'days31to60', 'days61to90', 'over90'] as const
