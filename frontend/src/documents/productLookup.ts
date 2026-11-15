/**
 * Finding products for document lines.
 *  - lookupProducts(q): the backend lookup (exact code / barcode / packaging barcode first, else code or name
 *    containing q). Used by the "Scanner / code" field and the product search.
 *  - useProductInfos(ids): the product details a line needs (packagings, lot / expiry tracking), cached for a
 *    minute, one request per product however many lines use it.
 */
import { useQueries } from '@tanstack/react-query'
import { api } from '../api/client'
import type { ProductDetail } from '../masterdata/types'
import type { ProductLookupResult } from './types'

/** `priceLevelId`: the customer's price level (sales): the answer's unitPriceHt is that level's price. */
export function lookupProducts(q: string, signal?: AbortSignal, priceLevelId?: number | null): Promise<ProductLookupResult[]> {
  const level = priceLevelId === undefined || priceLevelId === null ? '' : `&priceLevelId=${priceLevelId}`
  return api.get<ProductLookupResult[]>(`/masterdata/products/lookup?q=${encodeURIComponent(q)}${level}`, { signal })
}

/** True when the line's product needs a lot (lot or expiry tracking: a lot carries the expiry, BLUEPRINT Group 5). */
export function needsLot(product: Pick<ProductDetail, 'trackLots' | 'trackExpiry'> | undefined): boolean {
  return product !== undefined && (product.trackLots || product.trackExpiry)
}

export const PRODUCT_INFO_KEY = ['documents', 'product'] as const

/** Product details by id (undefined while loading). */
export function useProductInfos(ids: readonly number[]): Map<number, ProductDetail> {
  const unique = [...new Set(ids)]
  const results = useQueries({
    queries: unique.map((id) => ({
      queryKey: [...PRODUCT_INFO_KEY, id],
      queryFn: ({ signal }: { signal: AbortSignal }) => api.get<ProductDetail>(`/masterdata/products/${id}`, { signal }),
      staleTime: 60_000,
    })),
  })
  const map = new Map<number, ProductDetail>()
  results.forEach((result, i) => {
    if (result.data !== undefined) map.set(unique[i], result.data)
  })
  return map
}
