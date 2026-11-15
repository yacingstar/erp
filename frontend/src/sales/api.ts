/**
 * Every call of the sales screens (reports 17 / 18 / 19, SalesController.java). Permissions: sales.view to read;
 * sales.create (credit notes: sales.credit_note) for drafts; sales.validate / sales.cancel; sales.counter for the
 * counter sale. Inside the requests: sales.price_override, sales.credit_override, masterdata.cost.view.
 */
import { useQuery } from '@tanstack/react-query'
import { api } from '../api/client'
import type { Page } from '../crud/listQuery'
import type {
  CounterRequest,
  CustomerExposure,
  SalesConfirmations,
  SalesDetail,
  SalesDocType,
  SalesListItem,
  SalesMargin,
  SalesRequest,
  SalesSettings,
} from './types'

const BASE = '/sales/documents'

export const SALES_KEY = ['sales'] as const
export const SALES_DETAIL_KEY = ['sales', 'documents', 'detail'] as const
export const SALES_LIST_KEY = ['sales', 'documents'] as const
export const SALES_SETTINGS_KEY = ['sales', 'settings'] as const

export const salesApi = {
  list: (query: string, signal?: AbortSignal) => api.get<Page<SalesListItem>>(`${BASE}?${query}`, { signal }),
  get: (id: number, signal?: AbortSignal) => api.get<SalesDetail>(`${BASE}/${id}`, { signal }),
  create: (body: SalesRequest) => api.post<SalesDetail>(BASE, body),
  update: (id: number, body: SalesRequest) => api.put<SalesDetail>(`${BASE}/${id}`, body),
  remove: (id: number) => api.delete(`${BASE}/${id}`),
  /** `flags`: the confirmations the user gave after a 409 (acceptBelowCost, acceptCreditLimitOverride) */
  validate: (id: number, flags: SalesConfirmations = {}) => api.post<SalesDetail>(`${BASE}/${id}/validate`, flags),
  cancel: (id: number, reason: string) => api.post<SalesDetail>(`${BASE}/${id}/cancel`, { reason }),
  /** validated proforma → a new DELIVERY / direct INVOICE draft with its lines */
  convert: (id: number, targetType: 'DELIVERY' | 'INVOICE') => api.post<SalesDetail>(`${BASE}/${id}/convert`, { targetType }),
  margin: (id: number, signal?: AbortSignal) => api.get<SalesMargin>(`${BASE}/${id}/margin`, { signal }),
  /** validated deliveries of the customer on no invoice yet (not even a draft one) */
  deliveriesNotInvoiced: (customerId: number, signal?: AbortSignal) =>
    api.get<SalesListItem[]>(`/sales/deliveries/not-invoiced?customerId=${customerId}`, { signal }),
  /** validated invoices of a customer (source of a credit note) */
  validatedInvoices: (customerId: number, signal?: AbortSignal) =>
    api.get<Page<SalesListItem>>(`${BASE}?docType=INVOICE&status=VALIDATED&customerId=${customerId}&page=0&size=200`, {
      signal,
    }),
  counter: (body: CounterRequest) => api.post<SalesDetail>('/sales/counter', body),
  exposure: (customerId: number, signal?: AbortSignal) =>
    api.get<CustomerExposure>(`/sales/customers/${customerId}/exposure`, { signal }),
  settings: (signal?: AbortSignal) => api.get<SalesSettings>('/sales/settings', { signal }),
}

/** The company settings the sales / print screens need (max discount, print language, tax regime, stamp brackets). */
export function useSalesSettings() {
  return useQuery({ queryKey: SALES_SETTINGS_KEY, queryFn: ({ signal }) => salesApi.settings(signal), staleTime: 60_000 })
}

/** URL segment of each type: /app/sales/proformas, /deliveries, /invoices, /credit-notes. */
export const KIND_OF_TYPE: Record<SalesDocType, string> = {
  PROFORMA: 'proformas',
  DELIVERY: 'deliveries',
  INVOICE: 'invoices',
  CREDIT_NOTE: 'credit-notes',
}

export const TYPE_OF_KIND: Record<string, SalesDocType | undefined> = {
  proformas: 'PROFORMA',
  deliveries: 'DELIVERY',
  invoices: 'INVOICE',
  'credit-notes': 'CREDIT_NOTE',
}

export function salesPath(docType: SalesDocType, id: number | 'new'): string {
  return `/app/sales/${KIND_OF_TYPE[docType]}/${id}`
}
