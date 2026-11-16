/**
 * Every call of the purchase screens (report 15, PurchaseController.java). Permissions: purchases.view to read;
 * purchases.create (credit notes: purchases.credit_note) for drafts; purchases.validate / purchases.cancel.
 */
import { api } from '../api/client'
import type { Page } from '../crud/listQuery'
import type {
  LandedCost,
  LandedCostRequest,
  LastPurchasePrice,
  PurchaseDetail,
  PurchaseDocType,
  PurchaseListItem,
  PurchaseRequest,
} from './types'

const BASE = '/purchases/documents'

export const PURCHASES_KEY = ['purchases'] as const
export const PURCHASE_DETAIL_KEY = ['purchases', 'documents', 'detail'] as const
export const PURCHASE_LIST_KEY = ['purchases', 'documents'] as const

export const purchasesApi = {
  list: (query: string, signal?: AbortSignal) => api.get<Page<PurchaseListItem>>(`${BASE}?${query}`, { signal }),
  get: (id: number, signal?: AbortSignal) => api.get<PurchaseDetail>(`${BASE}/${id}`, { signal }),
  create: (body: PurchaseRequest) => api.post<PurchaseDetail>(BASE, body),
  update: (id: number, body: PurchaseRequest) => api.put<PurchaseDetail>(`${BASE}/${id}`, body),
  remove: (id: number) => api.delete(`${BASE}/${id}`),
  validate: (id: number) => api.post<PurchaseDetail>(`${BASE}/${id}/validate`),
  cancel: (id: number, reason: string) => api.post<PurchaseDetail>(`${BASE}/${id}/cancel`, { reason }),
  /** ORDER partly received: close the remaining quantity (« Soldée », purchases.cancel) */
  close: (id: number, reason: string) => api.post<PurchaseDetail>(`${BASE}/${id}/close`, { reason }),
  addLandedCost: (id: number, body: LandedCostRequest) => api.post<PurchaseDetail>(`${BASE}/${id}/landed-costs`, body),
  updateLandedCost: (id: number, costId: number, body: LandedCostRequest) =>
    api.put<PurchaseDetail>(`${BASE}/${id}/landed-costs/${costId}`, body),
  deleteLandedCost: (id: number, costId: number) => api.delete<PurchaseDetail>(`${BASE}/${id}/landed-costs/${costId}`),
  landedCosts: (id: number) => api.get<LandedCost[]>(`${BASE}/${id}/landed-costs`),
  /** validated receptions of the supplier on no invoice yet */
  receiptsNotInvoiced: (supplierId: number, signal?: AbortSignal) =>
    api.get<PurchaseListItem[]>(`/purchases/receipts/not-invoiced?supplierId=${supplierId}`, { signal }),
  /** last purchase price of a product (in a packaging): this supplier's first, else any supplier's */
  lastPrice: (productId: number, packagingId: number | null, supplierId: number | undefined, signal?: AbortSignal) => {
    const params = new URLSearchParams({ productId: String(productId) })
    if (packagingId !== null) params.set('packagingId', String(packagingId))
    if (supplierId !== undefined) params.set('supplierId', String(supplierId))
    return api.get<LastPurchasePrice>(`/purchases/last-price?${params.toString()}`, { signal })
  },
  /** validated invoices of a supplier (source of a credit note) */
  validatedInvoices: (supplierId: number, signal?: AbortSignal) =>
    api.get<Page<PurchaseListItem>>(`${BASE}?docType=INVOICE&status=VALIDATED&supplierId=${supplierId}&page=0&size=200`, {
      signal,
    }),
}

/** URL segment of each type: /app/purchases/orders, /receipts, /invoices, /credit-notes. */
export const KIND_OF_TYPE: Record<PurchaseDocType, string> = {
  ORDER: 'orders',
  RECEIPT: 'receipts',
  INVOICE: 'invoices',
  CREDIT_NOTE: 'credit-notes',
}

export const TYPE_OF_KIND: Record<string, PurchaseDocType | undefined> = {
  orders: 'ORDER',
  receipts: 'RECEIPT',
  invoices: 'INVOICE',
  'credit-notes': 'CREDIT_NOTE',
}

export function purchasePath(docType: PurchaseDocType, id: number | 'new'): string {
  return `/app/purchases/${KIND_OF_TYPE[docType]}/${id}`
}
