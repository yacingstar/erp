/** JSON shapes of /api/stock (backend StockQueryDto, StockTransferDto, InventoryCountDto; report 15). */
import type { DocumentStatus } from '../documents/types'

export interface LotQuantity {
  lotId: number
  lotNumber: string
  expiryDate: string | null
  quantity: number
}

/** GET /stock/products/{id}/lots?depotId=: a lot with stock (> 0) in the depot, FEFO order. */
export interface LotInDepot {
  lotId: number
  lotNumber: string
  expiryDate: string | null
  quantity: number
  /** expiry date before today: FEFO never suggests it */
  expired: boolean
}

export interface LevelItem {
  depotId: number
  depotCode: string
  productId: number
  productCode: string
  nameFr: string
  nameAr: string | null
  baseUnitCode: string
  quantity: number
  minStock: number
  belowMin: boolean
  lots: LotQuantity[]
}

export interface DepotQuantity {
  depotId: number
  depotCode: string
  quantity: number
}

export interface CardMove {
  id: number
  moveDate: string
  depotId: number
  depotCode: string
  moveType: string
  quantity: number
  /** the depot's quantity right after this move */
  balance: number
  lotId?: number
  lotNumber?: string
  expiryDate?: string
  /** only with masterdata.cost.view */
  unitCost?: number
  source: { kind: string; lineId: number; documentType?: string; documentId?: number; number?: string }
  reversalOfMoveId?: number
}

export interface StockCard {
  productId: number
  productCode: string
  nameFr: string
  baseUnitCode: string
  from: string | null
  to: string | null
  openingBalances: DepotQuantity[]
  closingBalances: DepotQuantity[]
  moves: { items: CardMove[]; page: number; size: number; totalItems: number; totalPages: number }
}

export interface ValuationItem {
  productId: number
  productCode: string
  nameFr: string
  baseUnitCode: string
  quantity: number
  cmup: number
  value: number
}

export interface Valuation {
  items: ValuationItem[]
  page: number
  size: number
  totalItems: number
  totalPages: number
  totalValue: number
}

// ---------- transfers ----------

export interface TransferListItem {
  id: number
  number: string | null
  status: DocumentStatus
  docDate: string
  fromDepotId: number
  fromDepotCode: string
  toDepotId: number
  toDepotCode: string
  createdAt: string
}

export interface TransferLine {
  id: number
  lineNo: number
  productId: number
  productCode: string
  productName: string
  packagingId: number | null
  packagingName: string | null
  lotId: number | null
  lotNumber: string | null
  expiryDate: string | null
  quantity: number
  qtyBase: number
  baseUnitCode: string
}

export interface TransferDetail {
  id: number
  number: string | null
  status: DocumentStatus
  docDate: string
  fromDepotId: number
  fromDepotCode: string
  toDepotId: number
  toDepotCode: string
  notes: string | null
  lines: TransferLine[]
  validatedAt: string | null
  cancelledAt: string | null
  cancelReason: string | null
  createdAt: string
  updatedAt: string
  /** optimistic locking (V22): sent back by the PUT; another value = 409 STALE_VERSION */
  version: number
}

export interface TransferRequest {
  docDate?: string | null
  fromDepotId: number
  toDepotId: number
  notes?: string | null
  lines: { productId: number; packagingId?: number | null; lotId?: number | null; quantity: number }[]
}

// ---------- inventory counts ----------

export type CountKind = 'INITIAL' | 'COUNT'

export interface CountListItem {
  id: number
  kind: CountKind
  number: string | null
  status: DocumentStatus
  docDate: string
  depotId: number
  depotCode: string
  createdAt: string
}

export interface CountLine {
  id: number
  lineNo: number
  productId: number
  productCode: string
  productName: string
  baseUnitCode: string
  lotId?: number
  lotNumber?: string
  expiryDate?: string
  /** frozen at validation (0 before) */
  expectedQty?: number
  countedQty: number
  difference?: number
  unitCost?: number
  reason?: string
}

export interface CountDetail {
  id: number
  kind: CountKind
  number: string | null
  status: DocumentStatus
  docDate: string
  depotId: number
  depotCode: string
  notes: string | null
  lines: CountLine[]
  validatedAt: string | null
  createdAt: string
  updatedAt: string
  /** optimistic locking (V22): sent back by the PUT; another value = 409 STALE_VERSION */
  version: number
}

export interface CountRequest {
  kind: CountKind
  docDate?: string | null
  depotId: number
  notes?: string | null
  lines: {
    productId: number
    lotNumber?: string | null
    expiryDate?: string | null
    countedQty: number
    unitCost?: number | null
    reason?: string | null
  }[]
}
