/**
 * Pure logic of the counter screen and the sales prices (no React): easy to test.
 */
import { lineFromLookup, validNumber } from '../documents/editorLines'
import type { EditorLine, ProductLookupResult } from '../documents/types'
import type { PriceGrid } from '../masterdata/types'

/**
 * A scanned product at the counter: +1 on the line of the same product in the same packaging (wherever it is in the
 * list: the cashier scans the items in any order), otherwise a new line at the end. Returns the lines and the index.
 */
export function addToCounter(
  lines: readonly EditorLine[],
  result: ProductLookupResult,
  unitPriceHt: number | null,
): { lines: EditorLine[]; index: number } {
  const packagingId = result.packaging?.id ?? null
  const index = lines.findIndex((line) => line.productId === result.productId && line.packagingId === packagingId)
  if (index >= 0) {
    return {
      lines: lines.map((line, i) => (i === index ? { ...line, quantity: validNumber(line.quantity) + 1 } : line)),
      index,
    }
  }
  return { lines: [...lines, lineFromLookup(result, unitPriceHt)], index: lines.length }
}

/** +1 / -1 on a line; never below 1 (the delete button removes a line). */
export function stepQuantity(lines: readonly EditorLine[], index: number, step: 1 | -1): EditorLine[] {
  return lines.map((line, i) => (i === index ? { ...line, quantity: Math.max(1, validNumber(line.quantity) + step) } : line))
}

/** Change to give back: amount received - total TTC (2 decimals); null when nothing was typed. */
export function changeToGive(given: number | null | undefined, totalTtc: number | string): number | null {
  if (given === null || given === undefined || Number.isNaN(given)) return null
  return Math.round((given - Number(totalTtc)) * 100) / 100
}

/** The level price of a product in a packaging, from its price grid (stored price, else base x qty per package). */
export function levelPriceFromGrid(grid: PriceGrid, packagingId: number | null, priceLevelId: number): number | null {
  const row = grid.rows.find((r) => r.packagingId === packagingId)
  return row?.prices.find((p) => p.priceLevelId === priceLevelId)?.effectivePriceHt ?? null
}

/** The same, fetching the grid (cached by the caller); null when unknown or the call failed. */
export async function levelPriceOf(
  fetchGrid: (productId: number) => Promise<PriceGrid>,
  productId: number,
  packagingId: number | null,
  priceLevelId: number | undefined,
): Promise<number | null> {
  if (priceLevelId === undefined) return null
  try {
    return levelPriceFromGrid(await fetchGrid(productId), packagingId, priceLevelId)
  } catch {
    return null
  }
}

/** The 80 mm ticket of a counter sale (the company's default language). */
export function ticketUrl(id: number): string {
  return `/api/sales/documents/${id}/ticket`
}

/** localStorage may be missing or refuse (private window, blocked site data): never break the screen for it. */
export const safeStorage = {
  get(key: string): string | null {
    try {
      return window.localStorage.getItem(key)
    } catch {
      return null
    }
  },
  set(key: string, value: string): void {
    try {
      window.localStorage.setItem(key, value)
    } catch {
      // ignored: the choice is asked again next time
    }
  },
}

export function counterDepotKey(companyId: number | undefined): string {
  return `erp.counter.depot.${companyId ?? 0}`
}
