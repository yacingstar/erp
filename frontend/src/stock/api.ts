/**
 * Every call of the stock screens (report 15: StockQueryController, StockTransferController,
 * InventoryCountController). Permissions: stock.view to read; stock.transfer / stock.count to change;
 * valuation and costs need masterdata.cost.view too.
 */
import { api } from '../api/client'
import type { Page } from '../crud/listQuery'
import type {
  CountDetail,
  CountListItem,
  CountRequest,
  LevelItem,
  LotInDepot,
  StockCard,
  TransferDetail,
  TransferListItem,
  TransferRequest,
  Valuation,
} from './types'

export const STOCK_KEY = ['stock'] as const
export const TRANSFER_LIST_KEY = ['stock', 'transfers'] as const
export const TRANSFER_DETAIL_KEY = ['stock', 'transfers', 'detail'] as const
export const COUNT_LIST_KEY = ['stock', 'counts'] as const
export const COUNT_DETAIL_KEY = ['stock', 'counts', 'detail'] as const

/** Query string without the empty values. */
export function queryOf(values: Record<string, string | number | boolean | null | undefined>): string {
  const params = new URLSearchParams()
  for (const [name, value] of Object.entries(values)) {
    if (value !== undefined && value !== null && value !== '' && value !== false) params.set(name, String(value))
  }
  return params.toString()
}

export const stockApi = {
  levels: (query: string, signal?: AbortSignal) => api.get<Page<LevelItem>>(`/stock/levels?${query}`, { signal }),
  card: (productId: number, query: string, signal?: AbortSignal) =>
    api.get<StockCard>(`/stock/products/${productId}/card?${query}`, { signal }),
  valuation: (query: string, signal?: AbortSignal) => api.get<Valuation>(`/stock/valuation?${query}`, { signal }),
  /** the lots of a product with stock in a depot, FEFO order (earliest expiry first), expired ones flagged */
  lots: (productId: number, depotId: number, signal?: AbortSignal) =>
    api.get<LotInDepot[]>(`/stock/products/${productId}/lots?depotId=${depotId}`, { signal }),

  transfers: {
    list: (query: string, signal?: AbortSignal) => api.get<Page<TransferListItem>>(`/stock/transfers?${query}`, { signal }),
    get: (id: number, signal?: AbortSignal) => api.get<TransferDetail>(`/stock/transfers/${id}`, { signal }),
    create: (body: TransferRequest) => api.post<TransferDetail>('/stock/transfers', body),
    update: (id: number, body: TransferRequest) => api.put<TransferDetail>(`/stock/transfers/${id}`, body),
    remove: (id: number) => api.delete(`/stock/transfers/${id}`),
    validate: (id: number) => api.post<TransferDetail>(`/stock/transfers/${id}/validate`),
    cancel: (id: number, reason: string) => api.post<TransferDetail>(`/stock/transfers/${id}/cancel`, { reason }),
  },

  counts: {
    list: (query: string, signal?: AbortSignal) => api.get<Page<CountListItem>>(`/stock/counts?${query}`, { signal }),
    get: (id: number, signal?: AbortSignal) => api.get<CountDetail>(`/stock/counts/${id}`, { signal }),
    create: (body: CountRequest) => api.post<CountDetail>('/stock/counts', body),
    update: (id: number, body: CountRequest) => api.put<CountDetail>(`/stock/counts/${id}`, body),
    remove: (id: number) => api.delete(`/stock/counts/${id}`),
    validate: (id: number) => api.post<CountDetail>(`/stock/counts/${id}/validate`),
  },
}
