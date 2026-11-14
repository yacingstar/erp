import { purchasePath } from '../purchases/api'
import type { PurchaseDocType } from '../purchases/types'
import type { CardMove } from './types'

/** Where a move's document opens: purchases, transfers, counts (sales later). */
export function documentLink(source: CardMove['source']): string | null {
  if (source.documentId === undefined || source.documentType === undefined) return null
  if (source.documentType.startsWith('PURCHASE_')) {
    return purchasePath(source.documentType.slice('PURCHASE_'.length) as PurchaseDocType, source.documentId)
  }
  if (source.documentType === 'STOCK_TRANSFER') return `/app/stock/transfers/${source.documentId}`
  if (source.documentType === 'INVENTORY_COUNT') return `/app/stock/counts/${source.documentId}`
  return null
}
