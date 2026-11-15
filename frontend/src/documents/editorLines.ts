/**
 * Pure functions on the lines of a document being edited (no React): easy to test, the same for every module.
 */
import { computeTotals, type StampDutyRule, type TotalsResult } from './totals'
import type { EditorLine, ProductLookupResult } from './types'

let counter = 0

/** A new browser-side key for a line. */
export function newLineKey(): string {
  counter += 1
  return `line-${counter}`
}

/** An empty line for a product found by the lookup (quantity 1). `unitPriceHt`: the module decides (sales price, none...). */
export function lineFromLookup(result: ProductLookupResult, unitPriceHt: number | null): EditorLine {
  return {
    key: newLineKey(),
    productId: result.productId,
    productCode: result.code,
    description: result.nameFr,
    packagingId: result.packaging?.id ?? null,
    lotNumber: null,
    expiryDate: null,
    lotId: null,
    quantity: 1,
    unitPriceHt,
    discountPct: 0,
    taxRatePct: result.taxRate,
    sourceLineId: null,
    fromSource: false,
  }
}

/**
 * A scanned / chosen product: +1 on the LAST line if it is the same product in the same packaging (a scanner
 * reads the same carton again), otherwise a new line at the end. Returns the new lines and the index touched.
 */
export function addScanned(
  lines: readonly EditorLine[],
  result: ProductLookupResult,
  unitPriceHt: number | null,
): { lines: EditorLine[]; index: number } {
  const last = lines.at(-1)
  const packagingId = result.packaging?.id ?? null
  if (last !== undefined && !last.fromSource && last.productId === result.productId && last.packagingId === packagingId) {
    const quantity = validNumber(last.quantity) + 1
    return { lines: [...lines.slice(0, -1), { ...last, quantity }], index: lines.length - 1 }
  }
  return { lines: [...lines, lineFromLookup(result, unitPriceHt)], index: lines.length }
}

/** A number of a form field for a calculation: null / NaN (not typed yet, or not a number) count as 0. */
export function validNumber(value: number | null | undefined): number {
  return value === null || value === undefined || Number.isNaN(value) ? 0 : value
}

/** Who pays no TVA (sales): a TVA-exempt or IFU customer, or our company under the IFU regime (BLUEPRINT Group 3). */
export interface TaxFlags {
  customerTvaExempt?: boolean
  customerIfu?: boolean
  companyIfu?: boolean
}

/**
 * Live preview of the totals while typing (the shared calculator, totals.ts). Values that are not numbers yet
 * count as 0; the server's totals replace these after every save. `flags`: no TVA for an exempt / IFU document.
 */
export function previewTotals(
  lines: readonly EditorLine[],
  globalDiscountPct: number | null | undefined,
  stampDuty: StampDutyRule = { kind: 'none' },
  flags: TaxFlags = {},
): TotalsResult {
  return computeTotals({
    lines: lines.map((line) => ({
      quantity: clamp(validNumber(line.quantity), 0, Number.MAX_SAFE_INTEGER),
      unitPriceHt: clamp(validNumber(line.unitPriceHt), 0, Number.MAX_SAFE_INTEGER),
      discountPct: clamp(validNumber(line.discountPct), 0, 100),
      taxRatePct: clamp(validNumber(line.taxRatePct), 0, 100),
    })),
    globalDiscountPct: clamp(validNumber(globalDiscountPct), 0, 100),
    stampDuty,
    customerTvaExempt: flags.customerTvaExempt === true,
    customerIfu: flags.customerIfu === true,
    companyIfu: flags.companyIfu === true,
  })
}

function clamp(value: number, min: number, max: number): number {
  return Math.min(Math.max(value, min), max)
}
