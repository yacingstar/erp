/**
 * Types shared by every document screen (purchases now, sales next): status, the line being edited, the product
 * lookup answer. A module's own API shapes live in its folder (purchases/types.ts, stock/types.ts).
 */
import type { Packaging } from '../masterdata/types'

/** Life cycle of every document: DRAFT → VALIDATED → CANCELLED (BLUEPRINT). */
export type DocumentStatus = 'DRAFT' | 'VALIDATED' | 'CANCELLED'

/**
 * One line while the user edits a document, the same for every document type. Quantities / prices are numbers
 * (null = empty field, NaN = text that is not a number yet); the request sent to the server is built from these.
 */
export interface EditorLine {
  /** stable React key, made in the browser (a new line has no server id yet) */
  key: string
  /** server line id, once saved */
  id?: number
  productId: number
  productCode: string
  description: string
  /** null = base unit */
  packagingId: number | null
  /** typed lot (receptions, counts) */
  lotNumber: string | null
  expiryDate: string | null
  /** an existing lot (transfers) */
  lotId: number | null
  quantity: number | null
  unitPriceHt: number | null
  discountPct: number | null
  /** TVA rate snapshot of the product (read only) */
  taxRatePct: number | null
  /** the line of the source document (order line of a reception, invoice line of a credit note) */
  sourceLineId: number | null
  /** true: product and packaging come from the source line and can't change */
  fromSource: boolean
  /** inventory counts: opening cost per base unit (INITIAL) and the reason of a difference */
  unitCost?: number | null
  reason?: string | null
}

/** GET /api/masterdata/products/lookup answer (backend ProductDto.LookupResult). */
export interface ProductLookupResult {
  productId: number
  code: string
  barcode: string | null
  nameFr: string
  nameAr: string | null
  baseUnitId: number
  baseUnitCode: string
  taxRateId: number
  taxRate: number
  /** CODE, BARCODE, PACKAGING_BARCODE (exact matches) or NAME (contains) */
  matchedBy: 'CODE' | 'BARCODE' | 'PACKAGING_BARCODE' | 'NAME'
  /** the packaging whose barcode was scanned, else null */
  packaging: Packaging | null
  priceLevelId: number
  /** SALES price of the level (purchases do not use it) */
  unitPriceHt: number | null
  priceSource: string | null
}
