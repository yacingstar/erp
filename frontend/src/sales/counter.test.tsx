import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { Me } from '../api/auth'
import type { ProductLookupResult } from '../documents/types'
import { formatMoney } from '../format/number'
import { changeLanguage } from '../i18n'
import { fakeBackend, renderRoutes, type FakeCall } from '../test/render'
import CounterPage from './CounterPage'
import { addToCounter, changeToGive, counterDepotKey } from './counterLogic'
import type { CustomerExposure, SalesDetail } from './types'

let openSpy: ReturnType<typeof vi.spyOn>

beforeEach(() => {
  openSpy = vi.spyOn(window, 'open').mockImplementation(() => ({ opener: {} }) as unknown as Window)
  window.localStorage.clear()
})

afterEach(async () => {
  cleanup()
  vi.unstubAllGlobals()
  openSpy.mockRestore()
  await changeLanguage('fr')
})

const CASHIER = ['masterdata.view', 'sales.view', 'sales.counter', 'stock.view']

const lookup = (id: number, code: string, name: string, price: number): ProductLookupResult => ({
  productId: id,
  code,
  barcode: null,
  nameFr: name,
  nameAr: null,
  baseUnitId: 1,
  baseUnitCode: 'PCS',
  taxRateId: 1,
  taxRate: 19,
  matchedBy: 'CODE',
  packaging: null,
  priceLevelId: 3,
  unitPriceHt: price,
  priceSource: 'LEVEL',
})
const RIZ = lookup(1, 'RIZ5', 'Riz 5 kg', 150)
const HUILE = lookup(2, 'HUILE', 'Huile 1 L', 100)

const COMPTOIR: CustomerExposure = {
  customerId: 99,
  customerCode: 'COMPTOIR',
  customerName: 'Client comptoir',
  counterCustomer: true,
  active: true,
  priceLevelId: 3,
  priceLevelName: 'Détail',
  paymentTermsDays: 0,
  taxRegime: 'NORMAL',
  tvaExempt: false,
  openingBalance: 0,
  invoices: 0,
  creditNotes: 0,
  paymentsIn: 0,
  balance: 0,
  openDeliveries: 0,
  creditLimit: null,
  available: null,
}

function soldInvoice(totalTtc: number): SalesDetail {
  return {
    id: 42,
    docType: 'INVOICE',
    status: 'VALIDATED',
    number: 'FA-2026-00042',
    docDate: '2026-11-15',
    currency: 'DZD',
    depotId: 7,
    depotCode: 'PRIN',
    customer: { id: 99, name: 'Client comptoir', taxRegime: 'NORMAL', tvaExempt: false },
    companyTaxRegime: 'NORMAL',
    priceLevelId: 3,
    movesStock: true,
    counterSale: true,
    paymentMethod: 'CASH',
    totals: { globalDiscountPct: 0, subtotalHt: 0, globalDiscountAmount: 0, totalHt: 0, totalTva: 0, stampDuty: 0, totalTtc },
    taxes: [],
    lines: [],
    createdAt: '2026-11-15T08:00:00Z',
    updatedAt: '2026-11-15T08:00:00Z',
    version: 1,
  }
}

type Extra = (method: string, url: string, body: unknown) => [number, unknown] | undefined

function backend(extra: Extra = () => undefined) {
  return fakeBackend((method, url, body) => {
    const answer = extra(method, url, body)
    if (answer !== undefined) return answer
    if (url === '/api/sales/settings') return [200, { maxDiscountPct: 0, documentLanguage: 'FR', taxRegime: 'NORMAL', stampDutyBrackets: [] }]
    if (url.startsWith('/api/masterdata/customers?q=COMPTOIR')) {
      return [200, { items: [{ id: 99, code: 'COMPTOIR', name: 'Client comptoir', active: true, priceLevelId: 3, creditLimit: null }], page: 0, size: 20, totalItems: 1, totalPages: 1 }]
    }
    if (url === '/api/sales/customers/99/exposure') return [200, COMPTOIR]
    if (url.startsWith('/api/masterdata/products/lookup?q=RIZ5')) return [200, [RIZ]]
    if (url.startsWith('/api/masterdata/products/lookup?q=HUILE')) return [200, [HUILE]]
    if (url.startsWith('/api/masterdata/products/lookup')) return [200, []]
    return [404, { code: 'NOT_FOUND', message: 'x' }]
  })
}

function open(options: Parameters<typeof renderRoutes>[2] = {}) {
  return renderRoutes({ '/app/sales/counter': <CounterPage />, '/app': <div>Accueil</div> }, '/app/sales/counter', {
    permissions: CASHIER,
    ...options,
  })
}

const scanInput = () => screen.getByLabelText('Scanner / code')
const rows = () => [...document.querySelectorAll<HTMLTableRowElement>('.ant-table-tbody tr.ant-table-row')]
const qty = (index: number) => screen.getByTestId(`qty-${index}`).textContent

async function scan(code: string) {
  const input = scanInput()
  fireEvent.change(input, { target: { value: code } })
  await act(async () => {
    fireEvent.keyDown(input, { key: 'Enter', code: 'Enter', keyCode: 13 })
    fireEvent.keyUp(input, { key: 'Enter', code: 'Enter', keyCode: 13 })
  })
}

async function key(name: string) {
  await act(async () => {
    fireEvent.keyDown(window, { key: name })
  })
}

const counterCalls = (calls: FakeCall[]) => calls.filter((c) => c.method === 'POST' && c.url === '/api/sales/counter')

describe('counter logic', () => {
  it('a product already in the sale is +1 wherever its line is; another one is a new line', () => {
    let lines = addToCounter([], RIZ, 150).lines
    lines = addToCounter(lines, HUILE, 100).lines
    const again = addToCounter(lines, RIZ, 150)
    expect(again.index).toBe(0)
    expect(again.lines.map((l) => l.quantity)).toEqual([2, 1])
  })

  it('change to give back, to the cent', () => {
    expect(changeToGive(500, '357.00')).toBe(143)
    expect(changeToGive(null, 357)).toBeNull()
    expect(changeToGive(0.3, 0.1)).toBe(0.2)
  })
})

describe('counter screen', () => {
  it('scan adds a line, the same product again is +1, + / − change the quantity; the shortcuts are on screen', async () => {
    backend()
    await open()
    await waitFor(() => expect(document.activeElement).toBe(scanInput()))
    expect(screen.getByTestId('shortcuts').textContent).toContain('F9')
    expect(screen.getByTestId('counter-customer').textContent).toBe('Client comptoir')

    await scan('RIZ5')
    await waitFor(() => expect(rows()).toHaveLength(1))
    await scan('HUILE')
    await waitFor(() => expect(rows()).toHaveLength(2))
    await scan('RIZ5')
    await waitFor(() => expect(qty(0)).toBe('2'))
    expect(rows()).toHaveLength(2)
    fireEvent.click(screen.getByLabelText('Plus ligne 2'))
    expect(qty(1)).toBe('2')
    fireEvent.click(screen.getByLabelText('Moins ligne 2'))
    fireEvent.click(screen.getByLabelText('Moins ligne 2'))
    expect(qty(1)).toBe('1') // never below 1
    // 2 x 150 + 1 x 100 = 400.00 HT + 19 % = 476.00 TTC
    expect(screen.getByTestId('counter-total').textContent).toBe(formatMoney(476))
  })

  it('F9: Encaisser with the amount received → invoice number and change to give, ticket opened, ready for the next sale', async () => {
    const calls = backend((method, url) => (method === 'POST' && url === '/api/sales/counter' ? [201, soldInvoice(357)] : undefined))
    await open()
    await scan('RIZ5')
    await scan('RIZ5')
    await waitFor(() => expect(qty(0)).toBe('2'))
    expect(screen.getByTestId('counter-total').textContent).toBe(formatMoney(357))
    fireEvent.change(screen.getByLabelText('Montant reçu'), { target: { value: '500' } })
    expect(screen.getByTestId('counter-change').textContent).toBe(`À rendre : ${formatMoney(143)}`)

    await key('F9')
    await waitFor(() => expect(counterCalls(calls)).toHaveLength(1))
    expect(counterCalls(calls)[0].body).toEqual({
      customerId: null,
      depotId: 7,
      paymentMethod: 'CASH',
      treasuryAccountId: null,
      lines: [{ productId: 1, packagingId: null, quantity: 2, unitPriceHt: null, discountPct: 0 }],
    })
    await waitFor(() => expect(screen.getByTestId('last-sale').textContent).toContain(`Vente FA-2026-00042 enregistrée — ${formatMoney(357)}`))
    expect(screen.getByTestId('last-sale-change').textContent).toBe(`À rendre : ${formatMoney(143)}`)
    expect(openSpy).toHaveBeenCalledWith('/api/sales/documents/42/ticket', '_blank')
    // reset: no line, total 0, amount received empty, focus back on the scan field
    expect(rows()).toHaveLength(0)
    expect(screen.getByTestId('counter-total').textContent).toBe(formatMoney(0))
    expect(screen.getByLabelText<HTMLInputElement>('Montant reçu').value).toBe('')
    await waitFor(() => expect(document.activeElement).toBe(scanInput()))
  })

  it('F4 changes the payment method (no amount received for a card); below cost asks and sends again with acceptBelowCost', async () => {
    const calls = backend((method, url, body) => {
      if (method !== 'POST' || url !== '/api/sales/counter') return undefined
      return (body as { acceptBelowCost?: boolean }).acceptBelowCost === true
        ? [201, { ...soldInvoice(178.5), paymentMethod: 'CARD' }]
        : [409, { code: 'BELOW_COST_CONFIRMATION_REQUIRED', message: 'x', details: { lines: [{ lineNo: 1, productId: 1, productCode: 'RIZ5', netUnitPriceHt: 90, unitCost: 100, marginPerUnit: -10 }] } }]
    })
    await open({ permissions: [...CASHIER, 'masterdata.cost.view'] })
    await scan('RIZ5')
    await waitFor(() => expect(rows()).toHaveLength(1))
    await key('F4') // CASH → CHEQUE
    await key('F4') // → TRANSFER
    await key('F4') // → CARD
    const selected = [...document.querySelectorAll('.ant-segmented-item-selected')].map((item) => item.textContent)
    expect(selected).toContain('Carte') // (the other selected item is the language switch)
    expect(screen.queryByLabelText('Montant reçu')).toBeNull()

    await key('F9')
    fireEvent.click(await screen.findByRole('button', { name: 'Valider quand même' }))
    await waitFor(() => expect(screen.getByTestId('last-sale').textContent).toContain('Vente FA-2026-00042 enregistrée'))
    expect(counterCalls(calls).map((c) => (c.body as { acceptBelowCost?: boolean; paymentMethod: string }).acceptBelowCost)).toEqual([undefined, true])
    expect((counterCalls(calls)[1].body as { paymentMethod: string }).paymentMethod).toBe('CARD')
    expect(screen.queryByTestId('last-sale-change')).toBeNull()
  })

  it('INSUFFICIENT_STOCK is shown on the line row and the sale stays on screen', async () => {
    backend((method, url) =>
      method === 'POST' && url === '/api/sales/counter'
        ? [409, { code: 'INSUFFICIENT_STOCK', message: 'x', details: { productId: 2, productCode: 'HUILE', depotCode: 'PRIN', availableQuantity: 0, requestedQuantity: 1 } }]
        : undefined,
    )
    await open()
    await scan('RIZ5')
    await scan('HUILE')
    await waitFor(() => expect(rows()).toHaveLength(2))
    fireEvent.click(screen.getByRole('button', { name: 'Encaisser (F9)' }))
    await waitFor(() => expect(rows()[1].classList.contains('line-error')).toBe(true))
    expect(rows()[1].textContent).toContain('disponible 0, demandé 1')
    expect(rows()[0].classList.contains('line-error')).toBe(false)
    expect(openSpy).not.toHaveBeenCalled()
  })

  it('several depots: chosen once and remembered (localStorage)', async () => {
    const twoDepots = { me: (me: Me) => ({
      ...me,
      depots: [{ id: 7, code: 'PRIN', name: 'Dépôt principal' }, { id: 8, code: 'MAG2', name: 'Magasin 2' }],
    }) }
    backend()
    await open(twoDepots)
    expect((await screen.findAllByText('Choisissez le dépôt de cette caisse')).length).toBeGreaterThan(0)
    expect(window.localStorage.getItem(counterDepotKey(9))).toBeNull()
    cleanup()

    window.localStorage.setItem(counterDepotKey(9), '8')
    backend()
    await open(twoDepots)
    await waitFor(() => expect(document.activeElement).toBe(scanInput()))
    expect(screen.queryAllByText('Choisissez le dépôt de cette caisse')).toHaveLength(0)
    expect(document.querySelector('.ant-select-content, .ant-select-selection-item')?.textContent).toContain('MAG2')
  })

  it('Esc empties the sale after a confirmation', async () => {
    backend()
    await open()
    await scan('RIZ5')
    await waitFor(() => expect(rows()).toHaveLength(1))
    await key('Escape')
    fireEvent.click(await screen.findByRole('button', { name: 'Vider la vente' }))
    await waitFor(() => expect(rows()).toHaveLength(0))
  })

  it('works right to left in Arabic', async () => {
    backend()
    await open({ language: 'ar' })
    expect(document.documentElement.dir).toBe('rtl')
    expect(await screen.findByText('البيع بالمنضدة')).toBeTruthy()
    expect(screen.getByRole('button', { name: 'تحصيل (F9)' })).toBeTruthy()
  })
})

describe('counter screen: payment and cash session (prompt 21)', () => {
  const CAISSIER = [...CASHIER, 'payments.view', 'payments.receive', 'treasury.cash_session']
  const box = (open: boolean) => ({
    id: 9,
    code: 'CAISSE',
    name: 'Caisse principale',
    depotId: 7,
    depotCode: 'PRIN',
    balance: 1000,
    ...(open
      ? { openSession: { id: 30, accountId: 9, accountCode: 'CAISSE', accountName: 'Caisse principale', status: 'OPEN', openedAt: '2026-11-15T07:00:00Z', openingAmount: 1000, expectedAmount: 1357 } }
      : {}),
  })

  it('caisse fermée: a clear banner and « Ouvrir la caisse » instead of Encaisser; F9 opens the dialog with the balance proposed', async () => {
    const calls = backend((_method, url) => (url === '/api/treasury/cash-accounts' ? [200, [box(false)]] : undefined))
    await open({ permissions: CAISSIER })
    await waitFor(() => expect(screen.getByTestId('cash-closed-banner').textContent).toContain('Caisse fermée'))
    expect(screen.queryByRole('button', { name: 'Encaisser (F9)' })).toBeNull()
    expect(screen.getAllByRole('button', { name: 'Ouvrir la caisse' }).length).toBeGreaterThanOrEqual(1)
    await scan('RIZ5')
    await waitFor(() => expect(rows()).toHaveLength(1))
    await key('F9')
    const dialog = await screen.findByRole('dialog')
    expect(within(dialog).getByLabelText<HTMLInputElement>('Fond de caisse (espèces comptées)').value).toBe('1000')
    expect(counterCalls(calls)).toHaveLength(0)
  })

  it('caisse ouverte: no banner, Encaisser is there and the session shows its expected cash', async () => {
    backend((_method, url) => (url === '/api/treasury/cash-accounts' ? [200, [box(true)]] : undefined))
    await open({ permissions: CAISSIER })
    await waitFor(() => expect(screen.getByTestId('session-expected').textContent).toBe(`Caisse CAISSE ouverte — espèces attendues : ${formatMoney(1357)}`))
    expect(screen.queryByTestId('cash-closed-banner')).toBeNull()
    expect(screen.getByRole('button', { name: 'Encaisser (F9)' })).toBeTruthy()
  })

  it('NO_OPEN_CASH_SESSION from the server shows the banner', async () => {
    backend((method, url) => {
      if (url === '/api/treasury/cash-accounts') return [200, [box(true)]]
      if (method === 'POST' && url === '/api/sales/counter') return [409, { code: 'NO_OPEN_CASH_SESSION', message: 'x', details: { treasuryAccountId: 9 } }]
      return undefined
    })
    await open({ permissions: CAISSIER })
    await waitFor(() => expect(screen.getByTestId('session-expected')).toBeTruthy())
    await scan('RIZ5')
    await waitFor(() => expect(rows()).toHaveLength(1))
    await key('F9')
    expect(await screen.findByText('La caisse est fermée : ouvrez la caisse avant d\'encaisser en espèces.')).toBeTruthy()
  })

  it('cheque: number, bank and due date are required before sending; then they are in the request', async () => {
    const calls = backend((method, url) => {
      if (url === '/api/treasury/cash-accounts') return [200, [box(true)]]
      if (method === 'POST' && url === '/api/sales/counter') return [201, { ...soldInvoice(178.5), paymentMethod: 'CHEQUE' }]
      return undefined
    })
    await open({ permissions: CAISSIER })
    await scan('RIZ5')
    await waitFor(() => expect(rows()).toHaveLength(1))
    await key('F4') // CASH → CHEQUE
    await waitFor(() => expect(screen.getByTestId('cheque-fields')).toBeTruthy())
    await key('F9')
    await waitFor(() => expect(screen.getAllByText("Chèque : numéro, banque et date d'échéance obligatoires.").length).toBeGreaterThan(0))
    expect(screen.getAllByText('Chèque : numéro, banque et date d\'échéance obligatoires.').length).toBeGreaterThan(0)
    expect(counterCalls(calls)).toHaveLength(0)

    fireEvent.change(screen.getByLabelText('N° du chèque / de la traite'), { target: { value: 'CH-77' } })
    fireEvent.change(screen.getByLabelText('Banque'), { target: { value: 'BADR' } })
    const due = screen.getByLabelText<HTMLInputElement>("Date d'échéance")
    fireEvent.mouseDown(due)
    fireEvent.change(due, { target: { value: '30/11/2026' } })
    fireEvent.keyDown(due, { key: 'Enter', code: 'Enter', keyCode: 13 })
    await key('F9')
    await waitFor(() => expect(counterCalls(calls)).toHaveLength(1))
    expect(counterCalls(calls)[0].body).toMatchObject({
      paymentMethod: 'CHEQUE',
      instrumentNumber: 'CH-77',
      instrumentBank: 'BADR',
      instrumentDueDate: '2026-11-30',
      drawerName: null,
    })
  })

  it('card: a cashier without treasury.view chooses among the counter bank accounts (prompt 22) and it is sent', async () => {
    const calls = backend((method, url) => {
      if (url === '/api/treasury/cash-accounts') return [200, [box(true)]]
      if (url === '/api/treasury/counter-bank-accounts') {
        return [200, [{ id: 12, code: 'BNA', name: 'BNA Blida' }, { id: 13, code: 'CCP', name: 'CCP Alger' }]]
      }
      if (method === 'POST' && url === '/api/sales/counter') return [201, { ...soldInvoice(178.5), paymentMethod: 'CARD' }]
      return undefined
    })
    await open({ permissions: CAISSIER })
    await scan('RIZ5')
    await waitFor(() => expect(rows()).toHaveLength(1))
    fireEvent.click(screen.getByText('Carte'))
    fireEvent.mouseDown(await screen.findByLabelText('Compte'))
    await waitFor(() => expect([...document.querySelectorAll('.ant-select-item-option')].map((o) => o.textContent)).toEqual(['BNA — BNA Blida', 'CCP — CCP Alger']))
    fireEvent.click([...document.querySelectorAll<HTMLElement>('.ant-select-item-option')].find((o) => o.textContent === 'CCP — CCP Alger')!)
    await key('F9')
    await waitFor(() => expect(counterCalls(calls)).toHaveLength(1))
    expect(counterCalls(calls)[0].body).toMatchObject({ paymentMethod: 'CARD', treasuryAccountId: 13 })
    // the full account list (treasury.view) is never asked for
    expect(calls.some((c) => c.url.startsWith('/api/treasury/accounts'))).toBe(false)
  })

  it('« À terme » is offered only for a chosen customer, never for the Client comptoir', async () => {
    backend()
    await open()
    await waitFor(() => expect(screen.getByTestId('counter-customer').textContent).toBe('Client comptoir'))
    const methods = () => [...document.querySelectorAll('.ant-segmented-item-label')].map((l) => l.textContent)
    expect(methods()).toContain('Carte')
    expect(methods()).not.toContain('À terme')
    // F4 cycles over the four methods only: back to Espèces after Carte
    for (let i = 0; i < 4; i += 1) await key('F4')
    const selected = [...document.querySelectorAll('.ant-segmented-item-selected')].map((item) => item.textContent)
    expect(selected).toContain('Espèces')
  })
})
