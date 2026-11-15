/**
 * Sales documents ↔ the generic editor (documents/): converters, and the documents made from another one (credit
 * note from an invoice, invoice from delivery notes). Pure functions, tested in sales.test.tsx / salesLogic.test.ts.
 */
import { newLineKey, validNumber, type TaxFlags } from '../documents/editorLines'
import type { EditorLine } from '../documents/types'
import type { PaymentMethod, SalesDetail, SalesDocType, SalesLine, SalesLineRequest, SalesRequest, TaxRegime } from './types'

/** What the header form of a sales document holds (names = the request's field names). */
export interface SalesHeader {
  customerId?: number
  depotId?: number
  docDate: string | null
  dueDate: string | null
  globalDiscountPct: number | null
  paymentMethod: PaymentMethod | null
  sourceDocumentId: number | null
  deliveryIds: number[]
  returnsGoods: boolean | null
  notes: string | null
}

export const SALES_HEADER_FIELDS = [
  'customerId',
  'depotId',
  'docDate',
  'dueDate',
  'globalDiscountPct',
  'paymentMethod',
  'sourceDocumentId',
  'deliveryIds',
  'returnsGoods',
  'notes',
] as const

export const PAYMENT_METHODS: PaymentMethod[] = ['CASH', 'CHEQUE', 'TRANSFER', 'CARD', 'TERM']

export function emptyHeader(depotId: number | undefined, today: string): SalesHeader {
  return {
    depotId,
    docDate: today,
    dueDate: null,
    globalDiscountPct: null,
    paymentMethod: null,
    sourceDocumentId: null,
    deliveryIds: [],
    returnsGoods: null,
    notes: null,
  }
}

export function editorLine(line: SalesLine): EditorLine {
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

export function fromDetail(detail: SalesDetail): { header: SalesHeader; lines: EditorLine[] } {
  return {
    header: {
      customerId: detail.customer.id,
      depotId: detail.depotId,
      docDate: detail.docDate,
      dueDate: detail.dueDate ?? null,
      globalDiscountPct: detail.totals.globalDiscountPct,
      paymentMethod: detail.paymentMethod ?? null,
      sourceDocumentId: detail.sourceDocumentId ?? null,
      deliveryIds: (detail.deliveries ?? []).map((d) => d.id),
      returnsGoods: detail.docType === 'CREDIT_NOTE' ? detail.movesStock : null,
      notes: detail.notes ?? null,
    },
    lines: detail.lines.map(editorLine),
  }
}

/** An invoice made from delivery notes: its lines are copied by the server, none are sent. */
export function isFromDeliveries(docType: SalesDocType, header: Pick<SalesHeader, 'deliveryIds'>): boolean {
  return docType === 'INVOICE' && (header.deliveryIds?.length ?? 0) > 0
}

/**
 * Is the unit price typed by the user? Not without sales.price_override (the server takes the customer's level
 * price, or the proforma's / invoice's price for a copied line), except on a FINANCIAL credit note (a price
 * correction: credit notes are not price-controlled, BLUEPRINT "Price control").
 */
export function priceTyped(docType: SalesDocType, header: Pick<SalesHeader, 'returnsGoods'>, canOverridePrice: boolean): boolean {
  return canOverridePrice || (docType === 'CREDIT_NOTE' && header.returnsGoods !== true)
}

/**
 * The request of the draft (PUT = the whole draft). Empty texts are sent as null. A price the user may not type is
 * sent EMPTY: the server fills in the level price (or the source line's), so it is never refused because the level
 * price changed meanwhile.
 */
export function toRequest(
  docType: SalesDocType,
  header: SalesHeader,
  lines: readonly EditorLine[],
  options: { canOverridePrice: boolean },
): SalesRequest {
  const text = (value: string | null | undefined) => (value === undefined || value === null || value.trim() === '' ? null : value.trim())
  const typed = priceTyped(docType, header, options.canOverridePrice)
  return {
    docType,
    customerId: header.customerId as number,
    depotId: header.depotId ?? null,
    docDate: header.docDate,
    dueDate: docType === 'INVOICE' || docType === 'PROFORMA' ? header.dueDate : null,
    globalDiscountPct: header.globalDiscountPct,
    paymentMethod: docType === 'INVOICE' || docType === 'PROFORMA' ? header.paymentMethod : null,
    sourceDocumentId: header.sourceDocumentId,
    deliveryIds: docType === 'INVOICE' ? header.deliveryIds : [],
    returnsGoods: docType === 'CREDIT_NOTE' ? header.returnsGoods === true : null,
    notes: text(header.notes),
    lines: isFromDeliveries(docType, header) ? [] : lines.map((line) => lineRequest(line, typed)),
  }
}

function lineRequest(line: EditorLine, priceTypedByUser: boolean): SalesLineRequest {
  return {
    productId: line.productId,
    packagingId: line.packagingId,
    lotId: line.lotId,
    quantity: line.quantity as number,
    unitPriceHt: priceTypedByUser ? line.unitPriceHt : null,
    discountPct: line.discountPct,
    sourceLineId: line.sourceLineId,
  }
}

/** Who pays no TVA on this document: the customer (exempt / IFU) or our company (IFU). */
export function taxFlags(
  customer: { tvaExempt: boolean; taxRegime: TaxRegime } | undefined,
  companyTaxRegime: TaxRegime | undefined,
): TaxFlags {
  return {
    customerTvaExempt: customer?.tvaExempt === true,
    customerIfu: customer?.taxRegime === 'IFU',
    companyIfu: companyTaxRegime === 'IFU',
  }
}

/** quantity in the line's packaging for `qtyBase` base units, cut down to 3 decimals (never above what is left). */
function inPackaging(line: SalesLine, qtyBase: number): number {
  const perPackage = line.quantity === 0 ? 1 : line.qtyBase / line.quantity
  return Math.floor((qtyBase / perPackage) * 1000 + 1e-6) / 1000
}

/**
 * "Créer un avoir" from a validated invoice:
 *  - returnsGoods (retour marchandise): each invoice line with what can still be returned (invoiced - returned);
 *  - financial (avoir financier): the invoice lines as they are, to correct price / quantity.
 * The depot is left empty: the server takes the invoice's (goods come back where they left).
 */
export function creditNoteFromInvoice(invoice: SalesDetail, returnsGoods: boolean, today: string): SalesRequest | null {
  const lines = invoice.lines
    .map((line) => ({
      quantity: returnsGoods ? inPackaging(line, line.qtyBase - validNumber(line.returnedQtyBase)) : line.quantity,
      unitPriceHt: line.unitPriceHt,
      discountPct: line.discountPct,
      sourceLineId: line.id,
    }))
    .filter((line) => line.quantity > 0)
  if (lines.length === 0) return null
  return {
    docType: 'CREDIT_NOTE',
    customerId: invoice.customer.id,
    depotId: null,
    docDate: today,
    sourceDocumentId: invoice.id,
    returnsGoods,
    globalDiscountPct: invoice.totals.globalDiscountPct,
    lines,
  }
}

/** Lines of a credit note being typed, from its invoice (same rules as creditNoteFromInvoice). */
export function creditNoteLines(invoice: SalesDetail, returnsGoods: boolean): EditorLine[] {
  return invoice.lines
    .map((line) => ({
      ...editorLine(line),
      id: undefined,
      quantity: returnsGoods ? inPackaging(line, line.qtyBase - validNumber(line.returnedQtyBase)) : line.quantity,
      sourceLineId: line.id,
      fromSource: true,
    }))
    .filter((line) => !returnsGoods || validNumber(line.quantity) > 0)
}

/** "Facturer": an invoice draft billing these validated delivery notes (lines copied by the server). */
export function invoiceFromDeliveries(customerId: number, depotId: number, deliveryIds: number[], today: string): SalesRequest {
  return { docType: 'INVOICE', customerId, depotId, docDate: today, deliveryIds, lines: [] }
}
