/**
 * Server errors of a document save / validate → where the editor shows them:
 *
 *  - a field "lines[2].quantity" (VALIDATION_ERROR, INVALID_REFERENCE, LOT_REQUIRED, EXPIRY_REQUIRED, LOT_NOT_TRACKED,
 *    LOT_EXPIRY_MISMATCH, DUPLICATE_LINE...)                            → under line 3 of the table (index 2)
 *  - QUANTITY_EXCEEDS_REMAINING / RETURN_EXCEEDS_INVOICED (details.sourceLineId) → the line copied from that source line
 *  - INSUFFICIENT_STOCK (details.productId, lotId)                       → the line of that product (and lot)
 *  - another field (depotId, supplierId, supplierInvoiceNumber...: DEPOT_NOT_ACCESSIBLE, DUPLICATE_SUPPLIER_INVOICE,
 *    INVALID_REFERENCE, VALIDATION_ERROR)                                → under that header field
 *  - anything else (NOT_DRAFT, EMPTY_DOCUMENT, FORBIDDEN, no network...)  → an alert above the document
 *
 * The line index sent by the server is the position in the request's `lines`, which is the order of the table.
 * The texts are errors.<CODE> in fr.json / ar.json, with the details as values (e.g. {{availableQuantity}}).
 */
import type { TFunction } from 'i18next'
import { ApiError } from '../api/client'
import { formatQuantity } from '../format/number'
import { errorMessage } from '../i18n/errorMessage'

export interface DocumentErrors {
  /** header field name → message */
  fields: Record<string, string>
  /** line index → message */
  lines: Record<number, string>
  /** text for the alert above the document; null when every error found its place */
  alert: string | null
}

export const NO_ERRORS: DocumentErrors = { fields: {}, lines: {}, alert: null }

/** What the mapper needs to know about each line, in table order. */
export interface LineRef {
  productId: number
  sourceLineId: number | null
  lotId?: number | null
  lotNumber?: string | null
}

const LINE_FIELD = /^lines\[(\d+)\]\.?(.*)$/

export function mapDocumentError(t: TFunction, error: unknown, lines: readonly LineRef[]): DocumentErrors {
  if (!(error instanceof ApiError)) return { fields: {}, lines: {}, alert: errorMessage(t, error) }
  const details = error.details
  const result: DocumentErrors = { fields: {}, lines: {}, alert: null }
  const message = messageOf(t, error)

  // VALIDATION_ERROR: several fields, each one to its place
  if (error.code === 'VALIDATION_ERROR' && typeof details.fields === 'object' && details.fields !== null) {
    for (const name of Object.keys(details.fields)) place(result, name, t('validation.invalid'), t)
    if (Object.keys(result.fields).length + Object.keys(result.lines).length > 0) return result
  }

  // errors about a source line or a product: find the line
  if (
    (error.code === 'QUANTITY_EXCEEDS_REMAINING' || error.code === 'RETURN_EXCEEDS_INVOICED') &&
    typeof details.sourceLineId === 'number'
  ) {
    const index = lines.findIndex((line) => line.sourceLineId === details.sourceLineId)
    if (index >= 0) return { ...result, lines: { [index]: message } }
  }
  if (error.code === 'INSUFFICIENT_STOCK' && typeof details.productId === 'number') {
    const sameProduct = (line: LineRef) => line.productId === details.productId
    const sameLot = (line: LineRef) =>
      details.lotId === null || details.lotId === undefined
        ? true
        : line.lotId === details.lotId || (line.lotNumber ?? null) === (details.lotNumber ?? null)
    let index = lines.findIndex((line) => sameProduct(line) && sameLot(line))
    if (index < 0) index = lines.findIndex(sameProduct)
    if (index >= 0) return { ...result, lines: { [index]: message } }
  }

  // an error that names its field
  if (typeof details.field === 'string') {
    place(result, details.field, message, t)
    return result
  }
  return { ...result, alert: message }
}

function place(result: DocumentErrors, name: string, message: string, t: TFunction) {
  const match = LINE_FIELD.exec(name)
  if (match !== null) {
    const index = Number(match[1])
    const field = match[2]
    const label = field !== '' ? t(`documents.lineField.${field}`, { defaultValue: '' }) : ''
    result.lines[index] = label !== '' ? `${label} : ${message}` : message
  } else {
    result.fields[name] = message
  }
}

/** The translated message, with quantities formatted like on screen. */
function messageOf(t: TFunction, error: ApiError): string {
  const d = error.details
  const quantities: Record<string, string> = {}
  for (const key of ['remainingQtyBase', 'requestedQtyBase', 'availableQuantity', 'requestedQuantity', 'resultingQuantity']) {
    if (typeof d[key] === 'number' || typeof d[key] === 'string') quantities[key] = formatQuantity(d[key] as number)
  }
  const formatted = new ApiError(error.status, error.code, error.message, {
    ...d,
    ...quantities,
    lotText: typeof d.lotNumber === 'string' && d.lotNumber !== '' ? t('documents.lotSuffix', { lot: d.lotNumber }) : '',
  })
  return errorMessage(t, formatted)
}
