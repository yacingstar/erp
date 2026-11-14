import { describe, expect, it } from 'vitest'
import { ApiError } from '../api/client'
import i18n, { changeLanguage } from '../i18n'
import { creditNoteLines, receptionFromOrder } from '../purchases/purchaseDocument'
import type { PurchaseDetail, PurchaseLine } from '../purchases/types'
import { mapDocumentError } from './documentErrors'
import { addScanned, previewTotals } from './editorLines'
import type { EditorLine, ProductLookupResult } from './types'

const t = i18n.t.bind(i18n)

const found = (productId: number, packagingId: number | null = null): ProductLookupResult => ({
  productId,
  code: `P${productId}`,
  barcode: null,
  nameFr: `Produit ${productId}`,
  nameAr: null,
  baseUnitId: 1,
  baseUnitCode: 'PCS',
  taxRateId: 1,
  taxRate: 19,
  matchedBy: 'CODE',
  packaging: packagingId === null ? null : { id: packagingId, name: 'Carton', qtyPerPackage: 12, barcode: null, active: true },
  priceLevelId: 1,
  unitPriceHt: 50,
  priceSource: 'LEVEL',
})

describe('addScanned (+1 rule)', () => {
  it('+1 only on the LAST line, same product AND same packaging', () => {
    let lines: EditorLine[] = []
    lines = addScanned(lines, found(1), null).lines
    lines = addScanned(lines, found(1), null).lines
    expect(lines.map((l) => l.quantity)).toEqual([2])
    lines = addScanned(lines, found(1, 20), null).lines // the carton: another line
    lines = addScanned(lines, found(2), null).lines
    lines = addScanned(lines, found(1), null).lines // same as line 1, but not the last line: new line
    expect(lines.map((l) => [l.productId, l.packagingId, l.quantity])).toEqual([
      [1, null, 2],
      [1, 20, 1],
      [2, null, 1],
      [1, null, 1],
    ])
  })

  it('never adds to a line copied from a source document; a typed price stays; the price is the module choice', () => {
    const copied: EditorLine = { ...addScanned([], found(1), null).lines[0], fromSource: true, sourceLineId: 9 }
    expect(addScanned([copied], found(1), null).lines).toHaveLength(2)
    expect(addScanned([], found(1), 42).lines[0].unitPriceHt).toBe(42)
  })

  it('the preview counts what is not a number yet as 0', () => {
    const line = { ...addScanned([], found(1), null).lines[0], quantity: Number.NaN, unitPriceHt: 10 }
    expect(previewTotals([line, { ...line, quantity: 2 }], null).totalTtc).toBe('23.80')
  })
})

describe('server errors → header field / line row / alert', () => {
  const lines = [
    { productId: 1, sourceLineId: null, lotId: null, lotNumber: null },
    { productId: 2, sourceLineId: null, lotId: 70, lotNumber: 'L1' },
    { productId: 2, sourceLineId: null, lotId: 71, lotNumber: 'L2' },
  ]
  const error = (status: number, code: string, details: Record<string, unknown>) => new ApiError(status, code, code, details)

  it('a field lines[i].x goes to line i', () => {
    const mapped = mapDocumentError(t, error(400, 'LOT_REQUIRED', { field: 'lines[1].lotNumber', productId: 2 }), lines)
    expect(mapped.lines).toEqual({ 1: 'Lot : Le numéro de lot est obligatoire pour ce produit.' })
    const many = mapDocumentError(t, error(400, 'VALIDATION_ERROR', { fields: { 'lines[0].quantity': 'x', docDate: 'y' } }), lines)
    expect(Object.keys(many.lines)).toEqual(['0'])
    expect(Object.keys(many.fields)).toEqual(['docDate'])
  })

  it('INSUFFICIENT_STOCK goes to the line of that product AND lot, with product / depot / lot / quantities', () => {
    const mapped = mapDocumentError(
      t,
      error(409, 'INSUFFICIENT_STOCK', {
        productId: 2,
        productCode: 'HUILE',
        depotId: 7,
        depotCode: 'PRIN',
        lotId: 71,
        lotNumber: 'L2',
        requestedQuantity: 5,
        availableQuantity: 2.5,
      }),
      lines,
    )
    expect(mapped.lines).toEqual({ 2: 'Stock insuffisant : HUILE au dépôt PRIN (lot L2) — disponible 2,5, demandé 5.' })
    expect(mapped.alert).toBeNull()
  })

  it('header errors: DEPOT_NOT_ACCESSIBLE, DUPLICATE_SUPPLIER_INVOICE; the rest is an alert', () => {
    expect(mapDocumentError(t, error(403, 'DEPOT_NOT_ACCESSIBLE', { field: 'toDepotId', depotId: 8 }), lines).fields).toEqual({
      toDepotId: "Vous n'avez pas accès à ce dépôt.",
    })
    expect(
      Object.keys(mapDocumentError(t, error(409, 'DUPLICATE_SUPPLIER_INVOICE', { field: 'supplierInvoiceNumber' }), lines).fields),
    ).toEqual(['supplierInvoiceNumber'])
    expect(mapDocumentError(t, error(409, 'NOT_DRAFT', { status: 'VALIDATED' }), lines).alert).toBe(
      'Seul un brouillon peut être modifié, supprimé ou validé.',
    )
  })

  it('every purchase / stock error code has a French AND an Arabic text', async () => {
    const codes = [
      'NOT_DRAFT', 'NOT_VALIDATED', 'EMPTY_DOCUMENT', 'QUANTITY_EXCEEDS_REMAINING', 'RETURN_EXCEEDS_INVOICED',
      'INSUFFICIENT_STOCK', 'DEPOT_NOT_ACCESSIBLE', 'DUPLICATE_SUPPLIER_INVOICE', 'RECEIPT_ALREADY_INVOICED',
      'RECEIPT_INVOICED', 'ORDER_HAS_RECEIPTS', 'NOT_CANCELLABLE', 'SOURCE_NOT_VALIDATED', 'LANDED_COSTS_NOT_ALLOWED',
      'LOT_REQUIRED', 'EXPIRY_REQUIRED', 'LOT_NOT_TRACKED', 'LOT_EXPIRY_MISMATCH', 'DUPLICATE_LINE', 'INVALID_REFERENCE',
      'VALIDATION_ERROR', 'FORBIDDEN', 'NOT_FOUND',
    ]
    for (const language of ['fr', 'ar'] as const) {
      await changeLanguage(language)
      for (const code of codes) expect(i18n.exists(`errors.${code}`), `${language} ${code}`).toBe(true)
    }
    await changeLanguage('fr')
  })

  it('Arabic: a credit note (avoir) is "إشعار دائن" everywhere, never the transliteration أفوار', () => {
    const arabic = JSON.stringify(i18n.getResourceBundle('ar', 'translation'))
    expect(arabic).not.toMatch(/أفوار|أفاتير|أفواراً/)
    expect(i18n.getFixedT('ar')('purchases.one.CREDIT_NOTE')).toBe('إشعار دائن للمورد')
    expect(i18n.getFixedT('ar')('purchases.createCreditNote')).toBe('إنشاء إشعار دائن')
  })
})

describe('documents made from another one', () => {
  const line = (id: number, extra: Partial<PurchaseLine>): PurchaseLine => ({
    id,
    lineNo: id,
    productId: id,
    productCode: `P${id}`,
    description: `Produit ${id}`,
    quantity: 5,
    qtyBase: 60,
    baseUnitCode: 'PCS',
    unitPriceHt: 400,
    discountPct: 2,
    taxRateId: 1,
    taxRatePct: 19,
    lineTotalHt: 1960,
    landedCostAmount: 0,
    packagingId: 20,
    ...extra,
  })
  const doc = (lines: PurchaseLine[]): PurchaseDetail =>
    ({
      id: 8,
      docType: 'ORDER',
      status: 'VALIDATED',
      depotId: 7,
      supplier: { id: 3, name: 'F' },
      totals: { globalDiscountPct: 5 },
      lines,
    }) as unknown as PurchaseDetail

  it('reception from an order: remaining quantity in the line packaging (cut to 3 decimals), nothing for received lines', () => {
    const body = receptionFromOrder(
      doc([line(1, { remainingQtyBase: 36 }), line(2, { remainingQtyBase: 0 }), line(3, { remainingQtyBase: 5 })]),
      '2026-11-14',
    )
    expect(body?.lines).toEqual([
      { productId: 1, packagingId: 20, quantity: 3, unitPriceHt: 400, discountPct: 2, sourceLineId: 1 },
      { productId: 3, packagingId: 20, quantity: 0.416, unitPriceHt: 400, discountPct: 2, sourceLineId: 3 }, // 5 / 12
    ])
    expect(body).toMatchObject({ docType: 'RECEIPT', sourceDocumentId: 8, supplierId: 3, depotId: 7, globalDiscountPct: 5 })
    expect(receptionFromOrder(doc([line(1, { remainingQtyBase: 0 })]), '2026-11-14')).toBeNull()
  })

  it('credit note lines: what can still be returned (retour), or the invoice lines as they are (financier)', () => {
    const invoice = doc([line(1, { returnedQtyBase: 24, lotId: 70, lotNumber: 'L1' }), line(2, { returnedQtyBase: 60 })])
    const returns = creditNoteLines(invoice, true)
    expect(returns.map((l) => [l.sourceLineId, l.quantity, l.lotId, l.fromSource])).toEqual([[1, 3, 70, true]])
    expect(creditNoteLines(invoice, false).map((l) => [l.sourceLineId, l.quantity])).toEqual([
      [1, 5],
      [2, 5],
    ])
  })
})
