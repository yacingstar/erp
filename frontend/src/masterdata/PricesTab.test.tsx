import { cleanup, fireEvent, screen, waitFor } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { changeLanguage } from '../i18n'
import { fakeBackend, renderScreen } from '../test/render'
import { cellKey, cellsToSave, effectivePrice, priceProblem, valuesFromGrid } from './priceGrid'
import { PriceGridEditor } from './PricesTab'
import type { PriceGrid } from './types'

/**
 * Product 5, base unit "KG": levels Gros (default) and Détail; one packaging "Carton" = 12 KG.
 * Gros base price 35.5, nothing else is stored: the Carton price is not set, so it is 35.5 x 12 = 426.
 */
const grid: PriceGrid = {
  productId: 5,
  version: 1,
  levels: [
    { id: 1, name: 'Gros', isDefault: true },
    { id: 2, name: 'Détail', isDefault: false },
  ],
  rows: [
    {
      packagingId: null,
      name: 'KG',
      qtyPerPackage: 1,
      prices: [
        { priceLevelId: 1, priceHt: 35.5, effectivePriceHt: 35.5 },
        { priceLevelId: 2, priceHt: null, effectivePriceHt: null },
      ],
    },
    {
      packagingId: 20,
      name: 'Carton',
      qtyPerPackage: 12,
      prices: [
        { priceLevelId: 1, priceHt: null, effectivePriceHt: 426 },
        { priceLevelId: 2, priceHt: null, effectivePriceHt: null },
      ],
    },
  ],
}

afterEach(async () => {
  cleanup()
  vi.unstubAllGlobals()
  await changeLanguage('fr')
})

async function renderGrid(canEdit: boolean, onDirtyChange = vi.fn()) {
  await renderScreen(<PriceGridEditor productId={5} baseUnitCode="KG" grid={grid} canEdit={canEdit} onDirtyChange={onDirtyChange} />)
  return { onDirtyChange }
}

const input = (level: string, row: string) => screen.getByLabelText(`${level} — ${row}`) as HTMLInputElement

describe('price grid logic', () => {
  it('the effective price of an empty packaging cell is base price x quantity', () => {
    expect(effectivePrice(35.5, 12)).toBe(426)
    expect(effectivePrice(0.3333, 3)).toBe(0.9999)
    expect(effectivePrice(null, 12)).toBeNull()
    expect(effectivePrice(undefined, 12)).toBeNull()
    expect(effectivePrice(Number.NaN, 12)).toBeNull()
  })

  it('a typed price is refused when it is not a number, negative, too precise or too big', () => {
    expect(priceProblem(null)).toBeNull()
    expect(priceProblem(0)).toBeNull()
    expect(priceProblem(12.3456)).toBeNull()
    expect(priceProblem(Number.NaN)).toBe('number')
    expect(priceProblem(-1)).toBe('negative')
    expect(priceProblem(1.23456)).toBe('decimals')
    expect(priceProblem(1e14)).toBe('tooBig')
  })

  it('values come from the server grid and only cells with a price are sent back', () => {
    const values = valuesFromGrid(grid)
    expect(values[cellKey(1, null)]).toBe(35.5)
    expect(values[cellKey(1, 20)]).toBeNull()
    expect(cellsToSave(grid, values)).toEqual([{ priceLevelId: 1, packagingId: null, priceHt: 35.5 }])
    expect(cellsToSave(grid, { ...values, [cellKey(2, 20)]: 99.9 })).toEqual([
      { priceLevelId: 1, packagingId: null, priceHt: 35.5 },
      { priceLevelId: 2, packagingId: 20, priceHt: 99.9 },
    ])
  })
})

describe('price grid screen', () => {
  it('one row per level, one column for the base unit and one per packaging', async () => {
    await renderGrid(true)
    expect(screen.getByRole('columnheader', { name: 'Unité de base (KG)' })).toBeTruthy()
    expect(screen.getByRole('columnheader', { name: /Carton/ })).toBeTruthy()
    expect(screen.getByText('Gros')).toBeTruthy()
    expect(screen.getByText('Détail')).toBeTruthy()
    expect(input('Gros', 'KG').value).toBe('35,5')
  })

  it('without the prices permission the cells are disabled and there is no Save button', async () => {
    await renderGrid(false)
    expect(input('Gros', 'KG').disabled).toBe(true)
    expect(input('Détail', 'Carton').disabled).toBe(true)
    expect(screen.queryByRole('button', { name: 'Enregistrer les prix' })).toBeNull()
    expect(screen.getByText(/ne pas les modifier|pas les modifier/)).toBeTruthy()
  })

  it('an empty packaging cell shows the effective price as a hint: = 426,00', async () => {
    await renderGrid(true)
    expect(input('Gros', 'Carton').value).toBe('')
    expect(input('Gros', 'Carton').placeholder).toBe('= 426,00')
    // no base price for Détail: no hint
    expect(input('Détail', 'Carton').placeholder).toBe('')
  })

  it('the hint follows the base price while it is typed', async () => {
    await renderGrid(true)
    fireEvent.change(input('Détail', 'KG'), { target: { value: '10,25' } })
    expect(input('Détail', 'Carton').placeholder).toBe('= 123,00') // 10.25 x 12
  })

  it('Save sends the whole grid: cells with a price, the others are left out', async () => {
    const calls = fakeBackend(() => [204, null])
    const { onDirtyChange } = await renderGrid(true)
    const save = screen.getByRole('button', { name: 'Enregistrer les prix' }) as HTMLButtonElement
    expect(save.disabled).toBe(true) // nothing changed yet

    fireEvent.change(input('Détail', 'KG'), { target: { value: '30' } })
    fireEvent.change(input('Gros', 'Carton'), { target: { value: '400,5' } }) // own price for the carton
    await waitFor(() => expect(onDirtyChange).toHaveBeenLastCalledWith(true))
    expect(save.disabled).toBe(false)

    fireEvent.click(save)
    await waitFor(() => expect(calls.some((call) => call.method === 'PUT')).toBe(true))
    const put = calls.find((call) => call.method === 'PUT')
    expect(put?.url).toBe('/api/masterdata/products/5/prices')
    expect(put?.body).toEqual({
      prices: [
        { priceLevelId: 1, packagingId: null, priceHt: 35.5 },
        { priceLevelId: 2, packagingId: null, priceHt: 30 },
        { priceLevelId: 1, packagingId: 20, priceHt: 400.5 },
      ],
      // the product's version read with the grid (optimistic locking, V22)
      version: 1,
    })
  })

  it('a wrong price blocks Save and says why; reset brings the saved values back', async () => {
    await renderGrid(true)
    fireEvent.change(input('Gros', 'KG'), { target: { value: '1,23456' } })
    expect(screen.getByText('4 décimales maximum')).toBeTruthy()
    expect((screen.getByRole('button', { name: 'Enregistrer les prix' }) as HTMLButtonElement).disabled).toBe(true)

    fireEvent.click(screen.getByRole('button', { name: 'Annuler les changements' }))
    expect(input('Gros', 'KG').value).toBe('35,5')
    expect(screen.queryByText('4 décimales maximum')).toBeNull()
  })

  it('accepts "." as well as ","', async () => {
    await renderGrid(true)
    fireEvent.change(input('Détail', 'KG'), { target: { value: '30.5' } })
    expect(input('Détail', 'Carton').placeholder).toBe('= 366,00')
  })
})
