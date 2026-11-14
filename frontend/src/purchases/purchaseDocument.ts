/**
 * Purchase documents ↔ the generic editor (documents/): converters, and the documents created from another one
 * (reception from an order, credit note from an invoice). Pure functions, tested in purchases.test.tsx.
 */
import { newLineKey, validNumber } from '../documents/editorLines'
import type { EditorLine } from '../documents/types'
import { purchasesApi } from './api'
import type { PaymentMethod, PurchaseDetail, PurchaseDocType, PurchaseLine, PurchaseLineRequest, PurchaseRequest } from './types'

/** What the header form of a purchase document holds (names = the request's field names). */
export interface PurchaseHeader {
  supplierId?: number
  depotId?: number
  docDate: string | null
  dueDate: string | null
  globalDiscountPct: number | null
  paymentMethod: PaymentMethod | null
  supplierInvoiceNumber: string | null
  supplierInvoiceDate: string | null
  stampDuty: number | null
  sourceDocumentId: number | null
  receiptIds: number[]
  returnsGoods: boolean | null
  notes: string | null
}

export const PURCHASE_HEADER_FIELDS = [
  'supplierId',
  'depotId',
  'docDate',
  'dueDate',
  'globalDiscountPct',
  'paymentMethod',
  'supplierInvoiceNumber',
  'supplierInvoiceDate',
  'stampDuty',
  'sourceDocumentId',
  'receiptIds',
  'returnsGoods',
  'notes',
] as const

export function emptyHeader(depotId: number | undefined, today: string): PurchaseHeader {
  return {
    depotId,
    docDate: today,
    dueDate: null,
    globalDiscountPct: null,
    paymentMethod: null,
    supplierInvoiceNumber: null,
    supplierInvoiceDate: null,
    stampDuty: null,
    sourceDocumentId: null,
    receiptIds: [],
    returnsGoods: null,
    notes: null,
  }
}

export function editorLine(line: PurchaseLine): EditorLine {
  return {
    key: newLineKey(),
    id: line.id,
    productId: line.productId,
    productCode: line.productCode,
    description: line.description,
    packagingId: line.packagingId ?? null,
    lotNumber: line.lotNumber ?? null,
    expiryDate: line.expiryDate ?? null,
    lotId: line.lotId ?? null,
    quantity: line.quantity,
    unitPriceHt: line.unitPriceHt,
    discountPct: line.discountPct,
    taxRatePct: line.taxRatePct,
    sourceLineId: line.sourceLineId ?? null,
    fromSource: line.sourceLineId !== undefined && line.sourceLineId !== null,
  }
}

export function fromDetail(detail: PurchaseDetail): { header: PurchaseHeader; lines: EditorLine[] } {
  return {
    header: {
      supplierId: detail.supplier.id,
      depotId: detail.depotId,
      docDate: detail.docDate,
      dueDate: detail.dueDate ?? null,
      globalDiscountPct: detail.totals.globalDiscountPct,
      paymentMethod: detail.paymentMethod ?? null,
      supplierInvoiceNumber: detail.supplierInvoiceNumber ?? null,
      supplierInvoiceDate: detail.supplierInvoiceDate ?? null,
      stampDuty: detail.docType === 'INVOICE' ? detail.totals.stampDuty : null,
      sourceDocumentId: detail.sourceDocumentId ?? null,
      receiptIds: (detail.receipts ?? []).map((r) => r.id),
      returnsGoods: detail.docType === 'CREDIT_NOTE' ? detail.movesStock : null,
      notes: detail.notes ?? null,
    },
    lines: detail.lines.map(editorLine),
  }
}

/** An invoice made from receptions: its lines are copied by the server, none are sent. */
export function isFromReceipts(docType: PurchaseDocType, header: Pick<PurchaseHeader, 'receiptIds'>): boolean {
  return docType === 'INVOICE' && header.receiptIds.length > 0
}

/** The request of the draft (PUT = the whole draft). Empty texts are sent as null. */
/**
 * Default unit price of a new purchase line: the last purchase price of the product in that packaging (the
 * supplier's own, else any supplier's), or none (null) when it was never bought or the call failed.
 */
export async function lastPurchasePrice(
  productId: number,
  packagingId: number | null,
  supplierId: number | undefined,
): Promise<number | null> {
  try {
    const last = await purchasesApi.lastPrice(productId, packagingId, supplierId)
    return last.found && last.unitPriceHt !== undefined ? last.unitPriceHt : null
  } catch {
    return null
  }
}

export function toRequest(docType: PurchaseDocType, header: PurchaseHeader, lines: readonly EditorLine[]): PurchaseRequest {
  const text = (value: string | null | undefined) => (value === undefined || value === null || value.trim() === '' ? null : value.trim())
  return {
    docType,
    supplierId: header.supplierId as number,
    depotId: header.depotId as number,
    docDate: header.docDate,
    dueDate: header.dueDate,
    globalDiscountPct: header.globalDiscountPct,
    paymentMethod: header.paymentMethod,
    supplierInvoiceNumber: docType === 'INVOICE' || docType === 'CREDIT_NOTE' ? text(header.supplierInvoiceNumber) : null,
    supplierInvoiceDate: docType === 'INVOICE' || docType === 'CREDIT_NOTE' ? header.supplierInvoiceDate : null,
    stampDuty: docType === 'INVOICE' ? header.stampDuty : null,
    sourceDocumentId: docType === 'RECEIPT' || docType === 'CREDIT_NOTE' ? header.sourceDocumentId : null,
    receiptIds: docType === 'INVOICE' ? header.receiptIds : [],
    returnsGoods: docType === 'CREDIT_NOTE' ? header.returnsGoods === true : null,
    notes: text(header.notes),
    lines: isFromReceipts(docType, header) ? [] : lines.map(lineRequest),
  }
}

function lineRequest(line: EditorLine): PurchaseLineRequest {
  return {
    productId: line.productId,
    packagingId: line.packagingId,
    lotNumber: line.lotNumber,
    expiryDate: line.expiryDate,
    quantity: line.quantity as number,
    unitPriceHt: line.unitPriceHt,
    discountPct: line.discountPct,
    sourceLineId: line.sourceLineId,
  }
}

/** quantity in the line's packaging for `qtyBase` base units, cut down to 3 decimals (never above what is left). */
function inPackaging(line: PurchaseLine, qtyBase: number): number {
  const perPackage = line.quantity === 0 ? 1 : line.qtyBase / line.quantity
  return Math.floor((qtyBase / perPackage) * 1000 + 1e-6) / 1000
}

/**
 * "Réceptionner": the draft of a reception of a validated order, with the REMAINING quantities (ordered minus
 * what validated receptions already received), in the order line's packaging and at its price.
 * null when nothing is left to receive.
 */
export function receptionFromOrder(order: PurchaseDetail, today: string): PurchaseRequest | null {
  const lines = order.lines
    .filter((line) => validNumber(line.remainingQtyBase) > 0)
    .map((line) => ({
      productId: line.productId,
      packagingId: line.packagingId ?? null,
      quantity: inPackaging(line, validNumber(line.remainingQtyBase)),
      unitPriceHt: line.unitPriceHt,
      discountPct: line.discountPct,
      sourceLineId: line.id,
    }))
    .filter((line) => line.quantity > 0)
  if (lines.length === 0) return null
  return {
    docType: 'RECEIPT',
    supplierId: order.supplier.id,
    depotId: order.depotId,
    docDate: today,
    globalDiscountPct: order.totals.globalDiscountPct,
    sourceDocumentId: order.id,
    lines,
  }
}

/**
 * Lines of a credit note made from a validated invoice:
 *  - returnsGoods (retour marchandise): each invoice line with what is still returnable (invoiced - returned);
 *  - financial (avoir financier, price correction): the invoice lines as they are, to change price / quantity.
 * Product, packaging and lot come from the invoice line (sourceLineId).
 */
export function creditNoteLines(invoice: PurchaseDetail, returnsGoods: boolean): EditorLine[] {
  return invoice.lines
    .map((line) => {
      const left = line.qtyBase - validNumber(line.returnedQtyBase)
      return {
        ...editorLine(line),
        id: undefined,
        lotNumber: null,
        expiryDate: null,
        lotId: line.lotId ?? null,
        quantity: returnsGoods ? inPackaging(line, left) : line.quantity,
        sourceLineId: line.id,
        fromSource: true,
      }
    })
    .filter((line) => !returnsGoods || validNumber(line.quantity) > 0)
}

export function creditNoteFromInvoice(invoice: PurchaseDetail, returnsGoods: boolean, today: string): PurchaseRequest {
  return {
    docType: 'CREDIT_NOTE',
    supplierId: invoice.supplier.id,
    depotId: invoice.depotId,
    docDate: today,
    sourceDocumentId: invoice.id,
    returnsGoods,
    globalDiscountPct: invoice.totals.globalDiscountPct,
    lines: creditNoteLines(invoice, returnsGoods).map((line) => ({
      quantity: line.quantity as number,
      unitPriceHt: line.unitPriceHt,
      discountPct: line.discountPct,
      sourceLineId: line.sourceLineId,
    })),
  }
}
