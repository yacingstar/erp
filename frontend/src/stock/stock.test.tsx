import { cleanup, fireEvent, screen, waitFor } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { fakeBackend, renderRoutes, renderScreen } from '../test/render'
import CountEditorPage from './CountEditorPage'
import StockLevelsPage from './StockLevelsPage'
import TransferEditorPage from './TransferEditorPage'
import type { CountDetail, LevelItem } from './types'

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

const STOCK = ['masterdata.view', 'stock.view', 'stock.transfer', 'stock.count']
const page = <T,>(items: T[]) => ({ items, page: 0, size: 50, totalItems: items.length, totalPages: 1 })
const rows = () => [...document.querySelectorAll<HTMLTableRowElement>('.ant-table-tbody tr.ant-table-row')]

const level = (code: string, quantity: number, minStock: number, extra: Partial<LevelItem> = {}): LevelItem => ({
  depotId: 7,
  depotCode: 'PRIN',
  productId: code.length,
  productCode: code,
  nameFr: `Produit ${code}`,
  nameAr: null,
  baseUnitCode: 'PCS',
  quantity,
  minStock,
  belowMin: quantity < minStock,
  lots: [],
  ...extra,
})

describe('Stock > Niveaux', () => {
  it('highlights rows below the minimum, sends the filters, shows the lots and expired ones', async () => {
    const calls = fakeBackend((_m, url) => {
      if (url.startsWith('/api/stock/levels')) {
        return [
          200,
          page([
            level('RIZ5', 2, 5, {
              lots: [
                { lotId: 1, lotNumber: 'L-OLD', expiryDate: '2020-01-31', quantity: 1 },
                { lotId: 2, lotNumber: 'L-NEW', expiryDate: '2099-12-31', quantity: 1 },
              ],
            }),
            level('HUILE', 40, 5),
          ]),
        ]
      }
      return [200, []]
    })
    await renderScreen(<StockLevelsPage />, { permissions: STOCK })
    await waitFor(() => expect(rows()).toHaveLength(2))
    expect(rows()[0].classList.contains('row-below-min')).toBe(true)
    expect(rows()[1].classList.contains('row-below-min')).toBe(false)
    expect(rows()[0].textContent).toContain('sous le min.')

    fireEvent.click(screen.getByRole('switch', { name: 'Sous le minimum' }))
    await waitFor(() => expect(calls.at(-1)?.url).toContain('belowMin=true'))

    fireEvent.click(rows()[0].querySelector('.ant-table-row-expand-icon') as HTMLElement)
    expect(await screen.findByText('L-OLD')).toBeTruthy()
    expect(screen.getByText(/31\/01\/2020 \(périmé\)/)).toBeTruthy()
  })
})

describe('Stock > Transferts', () => {
  it('a transfer to the same depot is refused before sending; the lines have no prices', async () => {
    const calls = fakeBackend((_m, url) => {
      if (url === '/api/masterdata/products/1') {
        return [200, { id: 1, code: 'RIZ5', nameFr: 'Riz', baseUnitCode: 'PCS', trackLots: false, trackExpiry: false, packagings: [] }]
      }
      if (url.startsWith('/api/masterdata/products/lookup')) {
        return [200, [{ productId: 1, code: 'RIZ5', nameFr: 'Riz', taxRate: 19, matchedBy: 'CODE', packaging: null }]]
      }
      return [200, []]
    })
    await renderRoutes({ '/app/stock/transfers/:id': <TransferEditorPage /> }, '/app/stock/transfers/new', { permissions: STOCK })
    const input = await screen.findByLabelText('Scanner / code')
    fireEvent.change(input, { target: { value: 'RIZ5' } })
    fireEvent.keyDown(input, { key: 'Enter', keyCode: 13 })
    fireEvent.keyUp(input, { key: 'Enter', keyCode: 13 })
    await waitFor(() => expect(rows()).toHaveLength(1))
    expect(screen.queryByLabelText('Prix unitaire HT ligne 1')).toBeNull()

    // to: the same depot as from (the only depot of the test user)
    fireEvent.mouseDown(screen.getAllByRole('combobox')[1])
    fireEvent.click((await screen.findAllByText('PRIN — Dépôt principal')).at(-1) as HTMLElement)
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer le brouillon' }))
    expect(await screen.findByText('Choisissez un autre dépôt que le dépôt de départ.')).toBeTruthy()
    expect(calls.some((c) => c.method === 'POST' && c.url === '/api/stock/transfers')).toBe(false)
  })
})

describe('Stock > Transferts: lots of the source depot', () => {
  it('the lot list comes from GET /stock/products/{id}/lots (FEFO order), expired lots are marked', async () => {
    const calls = fakeBackend((_m, url) => {
      if (url === '/api/masterdata/products/2') {
        return [200, { id: 2, code: 'LAIT', nameFr: 'Lait', baseUnitCode: 'PCS', trackLots: true, trackExpiry: true, packagings: [] }]
      }
      if (url.startsWith('/api/masterdata/products/lookup')) {
        return [200, [{ productId: 2, code: 'LAIT', nameFr: 'Lait', taxRate: 19, matchedBy: 'CODE', packaging: null }]]
      }
      if (url === '/api/stock/products/2/lots?depotId=7') {
        return [
          200,
          [
            { lotId: 31, lotNumber: 'OLD', expiryDate: '2025-01-01', quantity: 4, expired: true },
            { lotId: 30, lotNumber: 'L1', expiryDate: '2027-01-31', quantity: 5, expired: false },
          ],
        ]
      }
      return [200, []]
    })
    await renderRoutes({ '/app/stock/transfers/:id': <TransferEditorPage /> }, '/app/stock/transfers/new', { permissions: STOCK })
    const input = await screen.findByLabelText('Scanner / code')
    fireEvent.change(input, { target: { value: 'LAIT' } })
    fireEvent.keyDown(input, { key: 'Enter', keyCode: 13 })
    fireEvent.keyUp(input, { key: 'Enter', keyCode: 13 })
    await waitFor(() => expect(rows()).toHaveLength(1))
    await waitFor(() => expect(calls.some((c) => c.url === '/api/stock/products/2/lots?depotId=7')).toBe(true))
    expect(calls.some((c) => c.url.startsWith('/api/stock/levels'))).toBe(false)

    fireEvent.mouseDown(await screen.findByLabelText('Lot / péremption ligne 1'))
    expect(await screen.findByText(/^OLD · 01\/01\/2025 \(4\) · périmé$/)).toBeTruthy()
    expect(screen.getByText(/^L1 · 31\/01\/2027 \(5\)$/)).toBeTruthy()
  })
})

describe('Stock > Inventaires', () => {
  it('a validated COUNT shows expected and difference per line, read only', async () => {
    const count: CountDetail = {
      id: 4,
      kind: 'COUNT',
      number: 'INV-2026-00001',
      status: 'VALIDATED',
      docDate: '2026-11-14',
      depotId: 7,
      depotCode: 'PRIN',
      notes: null,
      lines: [
        { id: 41, lineNo: 1, productId: 1, productCode: 'RIZ5', productName: 'Riz', baseUnitCode: 'PCS', expectedQty: 10, countedQty: 7, difference: -3 },
        { id: 42, lineNo: 2, productId: 2, productCode: 'HUILE', productName: 'Huile', baseUnitCode: 'PCS', expectedQty: 3, countedQty: 5, difference: 2 },
      ],
      validatedAt: '2026-11-14T10:00:00Z',
      createdAt: '2026-11-14T09:00:00Z',
      updatedAt: '2026-11-14T10:00:00Z',
      version: 1,
    }
    fakeBackend((_m, url) => (url === '/api/stock/counts/4' ? [200, count] : [200, { trackLots: false, trackExpiry: false, packagings: [] }]))
    await renderRoutes({ '/app/stock/counts/:id': <CountEditorPage /> }, '/app/stock/counts/4', { permissions: STOCK })
    await waitFor(() => expect(rows()).toHaveLength(2))
    expect(screen.getByTestId('document-number').textContent).toBe('INV-2026-00001')
    expect(document.querySelector('[data-difference="RIZ5"]')?.textContent).toBe('-3')
    expect(document.querySelector('[data-difference="HUILE"]')?.textContent).toBe('+2')
    expect(screen.getAllByText('Attendu').length).toBeGreaterThan(0)
    expect(screen.queryByLabelText('Quantité comptée ligne 1')).toBeNull()
    expect(screen.queryByRole('button', { name: 'Valider' })).toBeNull()
  })
})
