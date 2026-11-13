/**
 * The logic of the price grid (no screen): cell keys, values from / to the API, the effective-price hint and the
 * check of a typed price. Used by PricesTab.tsx and tested on its own.
 */
import { decimalPlaces, roundTo } from '../format/number'
import type { PriceCell, PriceGrid } from './types'

/** The key of a cell of the grid: the price level + the base unit ('base') or a packaging. */
export function cellKey(priceLevelId: number, packagingId: number | null): string {
  return `${priceLevelId}:${packagingId ?? 'base'}`
}

export type CellValues = Record<string, number | null>

/** The prices stored on the server, as editable cell values. */
export function valuesFromGrid(grid: PriceGrid): CellValues {
  const values: CellValues = {}
  for (const row of grid.rows) {
    for (const price of row.prices) values[cellKey(price.priceLevelId, row.packagingId)] = price.priceHt
  }
  return values
}

/**
 * What a packaging cell shows as a hint while it is empty: the base price x the quantity per packaging
 * (rounded to 4 decimals, like the backend). null when there is no base price.
 */
export function effectivePrice(basePrice: number | null | undefined, qtyPerPackage: number): number | null {
  return basePrice === null || basePrice === undefined || Number.isNaN(basePrice) ? null : roundTo(basePrice * qtyPerPackage, 4)
}

/** Why a typed price is refused (null = fine): not a number, negative, more than 4 decimals, too big. */
export function priceProblem(value: number | null | undefined): 'number' | 'negative' | 'decimals' | 'tooBig' | null {
  if (value === null || value === undefined) return null
  if (Number.isNaN(value)) return 'number'
  if (value < 0) return 'negative'
  if (value >= 1e14) return 'tooBig'
  if (decimalPlaces(String(value)) > 4) return 'decimals'
  return null
}

/** The cells to send: only those with a price (the others are removed by the server). */
export function cellsToSave(grid: PriceGrid, values: CellValues): PriceCell[] {
  const cells: PriceCell[] = []
  for (const row of grid.rows) {
    for (const level of grid.levels) {
      const priceHt = values[cellKey(level.id, row.packagingId)]
      if (priceHt !== null && priceHt !== undefined) cells.push({ priceLevelId: level.id, packagingId: row.packagingId, priceHt })
    }
  }
  return cells
}
