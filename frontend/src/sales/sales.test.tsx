import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { formatMoney } from '../format/number'
import { changeLanguage } from '../i18n'
import ar from '../i18n/ar.json'
import fr from '../i18n/fr.json'
import type { ProductDetail } from '../masterdata/types'
import { fakeBackend, renderRoutes, type FakeCall } from '../test/render'
import SalesEditorPage from './SalesEditorPage'
import type { CustomerExposure, SalesDetail, SalesLine, SalesSettings } from './types'

let openSpy: ReturnType<typeof vi.spyOn>

beforeEach(() => {
  openSpy = vi.spyOn(window, 'open').mockImplementation(() => null)
})

afterEach(async () => {
  cleanup()
  vi.unstubAllGlobals()
  openSpy.mockRestore()
  await changeLanguage('fr')
})

/** A Commercial who may also validate (no sales.price_override, no masterdata.cost.view). */
const SELLER = ['masterdata.view', 'sales.view', 'sales.create', 'sales.validate', 'sales.cancel', 'stock.view']
const MANAGER = [...SELLER, 'sales.price_override', 'sales.credit_override', 'sales.credit_note', 'masterdata.cost.view']

const RIZ: ProductDetail = {
  id: 1,
  code: 'RIZ5',
  barcode: null,
  nameFr: 'Riz 5 kg',
  nameAr: null,
  familyId: null,
  familyName: null,
  baseUnitId: 1,
  baseUnitCode: 'PCS',
  taxRateId: 1,
  taxRateCode: 'TVA19',
  taxRate: 19,
  minStock: 0,
  trackLots: false,
  trackExpiry: false,
  notes: null,
  active: true,
  packagings: [{ id: 20, name: 'Carton', qtyPerPackage: 12, barcode: '613000', active: true }],
  createdAt: '2026-11-01T10:00:00Z',
  updatedAt: '2026-11-01T10:00:00Z',
  version: 1,
}

const SETTINGS: SalesSettings = { maxDiscountPct: 5, documentLanguage: 'BILINGUAL', taxRegime: 'NORMAL', stampDutyBrackets: [] }

const EXPOSURE: CustomerExposure = {
  customerId: 3,
  customerCode: 'CL-1',
  customerName: 'Supérette El Amel',
  counterCustomer: false,
  active: true,
  priceLevelId: 1,
  priceLevelName: 'Gros',
  paymentTermsDays: 30,
  taxRegime: 'NORMAL',
  tvaExempt: false,
  openingBalance: 300,
  invoices: 0,
  creditNotes: 0,
  paymentsIn: 0,
  balance: 300,
  openDeliveries: 892.5,
  creditLimit: 1000,
  available: -192.5,
}

const serverLine = (id: number, quantity: number, price: number, extra: Partial<SalesLine> = {}): SalesLine => ({
  id,
  lineNo: id - 50,
  productId: 1,
  productCode: 'RIZ5',
  description: 'Riz 5 kg',
  quantity,
  qtyBase: quantity,
  baseUnitCode: 'PCS',
  unitPriceHt: price,
  discountPct: 0,
  taxRateId: 1,
  taxRatePct: 19,
  lineTotalHt: quantity * price,
  ...extra,
})

function sale(extra: Partial<SalesDetail> = {}): SalesDetail {
  return {
    id: 5,
    docType: 'INVOICE',
    status: 'DRAFT',
    docDate: '2026-11-14',
    currency: 'DZD',
    depotId: 7,
    depotCode: 'PRIN',
    customer: { id: 3, name: 'Supérette El Amel', taxRegime: 'NORMAL', tvaExempt: false },
    companyTaxRegime: 'NORMAL',
    priceLevelId: 1,
    movesStock: true,
    counterSale: false,
    paymentMethod: 'TERM',
    totals: { globalDiscountPct: 0, subtotalHt: 300, globalDiscountAmount: 0, totalHt: 300, totalTva: 57, stampDuty: 0, totalTtc: 357 },
    taxes: [{ ratePct: 19, baseHt: 300, tva: 57 }],
    lines: [serverLine(51, 2, 150)],
    createdAt: '2026-11-14T08:00:00Z',
    updatedAt: '2026-11-14T08:00:00Z',
    version: 1,
    ...extra,
  }
}

type Extra = (method: string, url: string, body: unknown) => [number, unknown] | undefined

function backend(docs: Record<number, SalesDetail>, extra: Extra = () => undefined, settings: SalesSettings = SETTINGS) {
  return fakeBackend((method, url, body) => {
    const answer = extra(method, url, body)
    if (answer !== undefined) return answer
    if (url === '/api/sales/settings') return [200, settings]
    if (url === '/api/sales/customers/3/exposure') return [200, EXPOSURE]
    if (url === '/api/masterdata/products/1') return [200, RIZ]
    if (url.startsWith('/api/masterdata/customers?')) {
      return [200, { items: [{ id: 3, code: 'CL-1', name: 'Supérette El Amel', active: true, priceLevelId: 1, creditLimit: 1000 }], page: 0, size: 20, totalItems: 1, totalPages: 1 }]
    }
    const match = /^\/api\/sales\/documents\/(\d+)$/.exec(url)
    if (method === 'GET' && match !== null && docs[Number(match[1])] !== undefined) return [200, docs[Number(match[1])]]
    return [404, { code: 'NOT_FOUND', message: 'x' }]
  })
}

const routes = {
  '/app/sales/:kind/:id': <SalesEditorPage />,
  '/app/sales/:kind': <div>Liste des ventes</div>,
}

function open(url: string, permissions = SELLER) {
  return renderRoutes(routes, url, { permissions })
}

const rows = () => [...document.querySelectorAll<HTMLTableRowElement>('.ant-table-tbody tr.ant-table-row')]

/**
 * "Valider" of the action bar, then "Valider" in its confirmation. Plain DOM queries: in jsdom antd never ends the
 * closing animation of a dialog, which then hides the rest of the page from role queries.
 */
async function clickValidate() {
  const outsideDialogs = (b: Element) => b.closest('.ant-modal-root') === null
  await waitFor(() => expect([...document.querySelectorAll('.ant-btn-loading')].filter(outsideDialogs)).toEqual([]))
  const bar = [...document.querySelectorAll('button')].find((b) => b.textContent === 'Valider' && outsideDialogs(b)) as HTMLElement
  fireEvent.click(bar)
  const confirm = await waitFor(() => {
    const dialog = [...document.querySelectorAll('.ant-modal')].find((m) => m.textContent?.includes('Valider ce document ?'))
    const ok = dialog === undefined ? undefined : [...dialog.querySelectorAll('button')].find((b) => b.textContent === 'Valider')
    expect(ok).toBeDefined()
    return ok as HTMLElement
  })
  fireEvent.click(confirm)
}

const marginHeader = () => [...document.querySelectorAll('th')].some((th) => th.textContent === 'Marge')

const validateCalls = (calls: FakeCall[]) => calls.filter((c) => c.method === 'POST' && c.url.endsWith('/validate'))

describe('sales editor: prices, discounts, customer panel', () => {
  it('without sales.price_override the unit price is read only and sent empty (the server takes the level price)', async () => {
    const calls = backend({ 5: sale() }, (method) => (method === 'PUT' ? [200, sale()] : undefined))
    await open('/app/sales/invoices/5')
    await waitFor(() => expect(rows()).toHaveLength(1))
    const price = screen.getByLabelText<HTMLInputElement>('Prix unitaire HT ligne 1')
    expect(price.readOnly).toBe(true)
    expect(price.value).toBe('150,00')
    expect(screen.getByTestId('price-rules').textContent).toBe('Prix du niveau du client (non modifiable) · Remise maximale : 5 %')

    fireEvent.change(screen.getByLabelText('Quantité ligne 1'), { target: { value: '3' } })
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer le brouillon' }))
    await waitFor(() => expect(calls.some((c) => c.method === 'PUT')).toBe(true))
    const put = calls.find((c) => c.method === 'PUT') as FakeCall
    expect((put.body as { lines: object[] }).lines[0]).toMatchObject({ productId: 1, quantity: 3, unitPriceHt: null })
  })

  it('with sales.price_override the price is typed and sent; no cap on discounts', async () => {
    const calls = backend({ 5: sale() }, (method) => (method === 'PUT' ? [200, sale()] : undefined))
    await open('/app/sales/invoices/5', MANAGER)
    await waitFor(() => expect(rows()).toHaveLength(1))
    const price = screen.getByLabelText<HTMLInputElement>('Prix unitaire HT ligne 1')
    expect(price.readOnly).toBe(false)
    expect(screen.queryByTestId('price-rules')).toBeNull()
    fireEvent.change(price, { target: { value: '140' } })
    fireEvent.change(screen.getByLabelText('Remise % ligne 1'), { target: { value: '20' } })
    expect(screen.getByLabelText('Remise % ligne 1').classList.contains('ant-input-status-error')).toBe(false)
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer le brouillon' }))
    await waitFor(() => expect(calls.some((c) => c.method === 'PUT')).toBe(true))
    expect(((calls.find((c) => c.method === 'PUT') as FakeCall).body as { lines: object[] }).lines[0]).toMatchObject({
      unitPriceHt: 140,
      discountPct: 20,
    })
  })

  it('discounts are capped at the company maximum: a line above it is red, a global discount above it is refused', async () => {
    const calls = backend({ 5: sale() })
    await open('/app/sales/invoices/5')
    await waitFor(() => expect(rows()).toHaveLength(1))
    const discount = screen.getByLabelText('Remise % ligne 1')
    expect(discount.getAttribute('title')).toBe('Remise maximale : 5 %')
    fireEvent.change(discount, { target: { value: '5' } })
    expect(screen.getByLabelText('Remise % ligne 1').classList.contains('ant-input-status-error')).toBe(false)
    fireEvent.change(screen.getByLabelText('Remise % ligne 1'), { target: { value: '6' } })
    expect(screen.getByLabelText('Remise % ligne 1').classList.contains('ant-input-status-error')).toBe(true)

    expect(screen.getAllByText('Remise maximale : 5 %').length).toBeGreaterThan(0) // hint under the global discount
    fireEvent.change(screen.getByLabelText('Remise globale'), { target: { value: '6' } })
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer le brouillon' }))
    expect(await screen.findByText('La valeur doit être au plus 5.')).toBeTruthy()
    expect(calls.some((c) => c.method === 'PUT')).toBe(false)
  })

  it('the customer panel shows price level, payment terms, credit limit, balance, open deliveries and available', async () => {
    backend({ 5: sale() })
    await open('/app/sales/invoices/5')
    const panel = await screen.findByTestId('exposure-panel')
    await waitFor(() => expect(panel.querySelector('[data-exposure="balance"]')).not.toBeNull())
    const value = (name: string) => panel.querySelector(`[data-exposure="${name}"]`)?.textContent
    expect(value('priceLevel')).toBe('Gros')
    expect(value('paymentTerms')).toBe('30 j')
    expect(value('creditLimit')).toBe(formatMoney(1000))
    expect(value('balance')).toBe(formatMoney(300))
    expect(value('openDeliveries')).toBe(formatMoney(892.5))
    expect(value('available')).toBe(formatMoney(-192.5))
    expect(panel.querySelector('[data-exposure="available"]')?.className).toContain('danger')
  })

  it('a TVA-exempt customer and an IFU company are shown; the preview has no TVA', async () => {
    const exempt = sale({ customer: { ...sale().customer, tvaExempt: true } })
    backend({ 5: exempt }, (_m, url) =>
      url === '/api/sales/customers/3/exposure' ? [200, { ...EXPOSURE, tvaExempt: true }] : undefined,
      { ...SETTINGS, taxRegime: 'IFU' },
    )
    await open('/app/sales/invoices/5', MANAGER)
    await waitFor(() => expect(rows()).toHaveLength(1))
    await waitFor(() => expect(screen.getByTestId('tax-mentions').textContent).toContain('Client exonéré de TVA'))
    fireEvent.change(screen.getByLabelText('Quantité ligne 1'), { target: { value: '4' } })
    await waitFor(() => expect(document.querySelector('[data-total="totalTtc"]')?.textContent).toBe(formatMoney(600)))
    expect(document.querySelector('[data-total="totalTva"]')?.textContent).toBe(formatMoney(0))
  })

  it('a cash invoice shows the stamp duty and warns when no bracket applies', async () => {
    const cash = sale({ paymentMethod: 'CASH', stampDutyNoBracket: true })
    backend({ 5: cash })
    await open('/app/sales/invoices/5')
    expect(await screen.findByText(/Aucune tranche de droit de timbre/)).toBeTruthy()
    expect(document.querySelector('[data-total="stampDuty"]')).not.toBeNull()
  })

  it('margin column and document margin only with masterdata.cost.view', async () => {
    const calls = backend({ 5: sale() }, (_m, url) =>
      url === '/api/sales/documents/5/margin'
        ? [200, { documentId: 5, lines: [{ lineNo: 1, productId: 1, productCode: 'RIZ5', qtyBase: 2, netHt: 300, unitCost: 100, cost: 200, margin: 100, marginPct: 33.33 }], netHt: 300, cost: 200, margin: 100, marginPct: 33.33, estimated: true }]
        : undefined,
    )
    await open('/app/sales/invoices/5', MANAGER)
    await waitFor(() => expect(marginHeader()).toBe(true))
    await waitFor(() => expect(document.querySelector('[data-margin="0"]')?.textContent).toBe(`${formatMoney(100)} (33,33 %)`))
    expect(document.querySelector('[data-total="margin"]')?.textContent).toContain('Marge estimée')
    cleanup()

    const sellerCalls = backend({ 5: sale() })
    await open('/app/sales/invoices/5')
    await waitFor(() => expect(rows()).toHaveLength(1))
    expect(marginHeader()).toBe(false)
    expect(document.querySelector('[data-margin]')).toBeNull()
    expect(sellerCalls.some((c) => c.url.endsWith('/margin'))).toBe(false)
    expect(calls.some((c) => c.url.endsWith('/margin'))).toBe(true)
  })
})

describe('sales editor: the server answers of a validation', () => {
  const validated = sale({ status: 'VALIDATED', number: 'FA-2026-00012', validatedAt: '2026-11-14T09:00:00Z' })
  const belowCost = [409, {
    code: 'BELOW_COST_CONFIRMATION_REQUIRED',
    message: 'x',
    details: { lines: [{ lineNo: 1, productId: 1, productCode: 'RIZ5', netUnitPriceHt: 90, unitCost: 100, marginPerUnit: -10 }] },
  }] as [number, unknown]
  const credit = (code: string) => [409, {
    code,
    message: 'x',
    details: { customerId: 3, balance: 300, openDeliveries: 357, document: 535.5, exposure: 1192.5, creditLimit: 1000, excess: 192.5 },
  }] as [number, unknown]

  it('BELOW_COST_CONFIRMATION_REQUIRED: the lines with price, cost and margin; "Valider quand même" sends acceptBelowCost', async () => {
    const calls = backend({ 5: sale() }, (method, url, body) => {
      if (method !== 'POST' || !url.endsWith('/validate')) return undefined
      return (body as { acceptBelowCost?: boolean }).acceptBelowCost === true ? [200, validated] : belowCost
    })
    await open('/app/sales/invoices/5', MANAGER)
    await waitFor(() => expect(rows()).toHaveLength(1))
    await clickValidate()
    expect(await screen.findByText('Vente sous le coût de revient')).toBeTruthy()
    const table = (await screen.findByText('Coût (CMUP)')).closest('table') as HTMLTableElement
    expect(table.textContent).toContain('RIZ5 Riz 5 kg')
    expect(table.textContent).toContain('90,00')
    expect(table.textContent).toContain('100,00')
    expect(table.textContent).toContain('-10,00')
    fireEvent.click(screen.getByRole('button', { name: 'Valider quand même' }))
    expect((await screen.findAllByText('Numéro attribué : FA-2026-00012')).length).toBeGreaterThan(0)
    expect(validateCalls(calls).map((c) => c.body)).toEqual([{}, { acceptBelowCost: true }])
  })

  it('below cost then credit limit: each confirmation is added, the last call carries both flags', async () => {
    const calls = backend({ 5: sale({ docType: 'DELIVERY', paymentMethod: undefined }) }, (method, url, body) => {
      if (method !== 'POST' || !url.endsWith('/validate')) return undefined
      const flags = body as { acceptBelowCost?: boolean; acceptCreditLimitOverride?: boolean }
      if (flags.acceptBelowCost !== true) return belowCost
      if (flags.acceptCreditLimitOverride !== true) return credit('CREDIT_LIMIT_CONFIRMATION_REQUIRED')
      return [200, { ...validated, docType: 'DELIVERY', number: 'BL-2026-00004' }]
    })
    await open('/app/sales/deliveries/5', MANAGER)
    await waitFor(() => expect(rows()).toHaveLength(1))
    await clickValidate()
    fireEvent.click(await screen.findByRole('button', { name: 'Valider quand même' }))
    expect(await screen.findByText('Plafond de crédit dépassé')).toBeTruthy()
    const value = (name: string) => document.querySelector(`[data-credit="${name}"]`)?.textContent
    await waitFor(() => expect(value('exposure')).toBe(formatMoney(1192.5)))
    expect(value('balance')).toBe(formatMoney(300))
    expect(value('openDeliveries')).toBe(formatMoney(357))
    expect(value('document')).toBe(formatMoney(535.5))
    expect(value('creditLimit')).toBe(formatMoney(1000))
    expect(value('excess')).toBe(formatMoney(192.5))
    fireEvent.click(screen.getByRole('button', { name: 'Valider quand même' }))
    expect((await screen.findAllByText('Numéro attribué : BL-2026-00004')).length).toBeGreaterThan(0)
    expect(validateCalls(calls).map((c) => c.body)).toEqual([
      {},
      { acceptBelowCost: true },
      { acceptBelowCost: true, acceptCreditLimitOverride: true },
    ])
  })

  it('CREDIT_LIMIT_EXCEEDED: the numbers, no override button, nothing sent again', async () => {
    const calls = backend({ 5: sale() }, (method, url) =>
      method === 'POST' && url.endsWith('/validate') ? credit('CREDIT_LIMIT_EXCEEDED') : undefined,
    )
    await open('/app/sales/invoices/5')
    await waitFor(() => expect(rows()).toHaveLength(1))
    await clickValidate()
    expect(await screen.findByText(/il ne peut pas être validé/)).toBeTruthy()
    await waitFor(() => expect(document.querySelector('[data-credit="excess"]')?.textContent).toBe(formatMoney(192.5)))
    expect(screen.queryByRole('button', { name: 'Valider quand même' })).toBeNull()
    fireEvent.click(screen.getAllByRole('button', { name: 'Fermer' }).at(-1) as HTMLElement)
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 50))
    })
    expect(validateCalls(calls)).toHaveLength(1)
    expect(screen.getByTestId('document-number').textContent).toBe('(sans numéro)')
  })

  it('BELOW_COST_NOT_ALLOWED: the products only (no cost), no override', async () => {
    const calls = backend({ 5: sale() }, (method, url) =>
      method === 'POST' && url.endsWith('/validate')
        ? [409, { code: 'BELOW_COST_NOT_ALLOWED', message: 'x', details: { products: [{ productId: 1, productCode: 'RIZ5' }] } }]
        : undefined,
    )
    await open('/app/sales/invoices/5')
    await waitFor(() => expect(rows()).toHaveLength(1))
    await clickValidate()
    expect(await screen.findByText('Vente à perte refusée')).toBeTruthy()
    expect(screen.getByTestId('below-cost-products').textContent).toBe('RIZ5 Riz 5 kg')
    expect(screen.queryByText('Coût (CMUP)')).toBeNull()
    expect(screen.queryByRole('button', { name: 'Valider quand même' })).toBeNull()
    expect(validateCalls(calls)).toHaveLength(1)
  })

  it('INSUFFICIENT_STOCK and EXPIRED_LOT are shown on the line row', async () => {
    let answer: [number, unknown] = [409, {
      code: 'INSUFFICIENT_STOCK',
      message: 'x',
      details: { productId: 1, productCode: 'RIZ5', depotCode: 'PRIN', availableQuantity: 1, requestedQuantity: 2 },
    }]
    backend({ 5: sale() }, (method, url) => (method === 'POST' && url.endsWith('/validate') ? answer : undefined))
    await open('/app/sales/invoices/5')
    await waitFor(() => expect(rows()).toHaveLength(1))
    await clickValidate()
    await waitFor(() => expect(rows()[0].classList.contains('line-error')).toBe(true))
    expect(within(rows()[0]).getByRole('alert').textContent).toContain('disponible 1, demandé 2')

    answer = [409, {
      code: 'EXPIRED_LOT',
      message: 'x',
      details: { field: 'lines[3].lotId', productId: 1, productCode: 'RIZ5', lotId: 9, lotNumber: 'L1', expiryDate: '2025-01-31' },
    }]
    await clickValidate()
    await waitFor(() => expect(within(rows()[0]).getByRole('alert').textContent).toContain('Le lot L1 de RIZ5 est périmé (31/01/2025)'))
  })

  it('PRICE_CHANGE_NOT_ALLOWED / DISCOUNT_EXCEEDS_MAX at save are shown on the line row', async () => {
    let answer: [number, unknown] = [403, {
      code: 'PRICE_CHANGE_NOT_ALLOWED',
      message: 'x',
      details: { field: 'lines[0].unitPriceHt', productId: 1, levelPrice: 155, unitPriceHt: 150 },
    }]
    backend({ 5: sale() }, (method) => (method === 'PUT' ? answer : undefined))
    await open('/app/sales/invoices/5')
    await waitFor(() => expect(rows()).toHaveLength(1))
    fireEvent.change(screen.getByLabelText('Quantité ligne 1'), { target: { value: '3' } })
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer le brouillon' }))
    await waitFor(() =>
      expect(within(rows()[0]).getByRole('alert').textContent).toBe(
        'Prix unitaire HT : Vous ne pouvez pas changer le prix de vente (prix du niveau : 155,00).',
      ),
    )
    answer = [403, { code: 'DISCOUNT_EXCEEDS_MAX', message: 'x', details: { field: 'lines[0].discountPct', maxDiscountPct: 5, discountPct: 6 } }]
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer le brouillon' }))
    await waitFor(() =>
      expect(within(rows()[0]).getByRole('alert').textContent).toBe('Remise : La remise dépasse le maximum autorisé (5 %).'),
    )
  })

  it('every sales error code of reports 17 / 18 / 19 has a French and an Arabic text', () => {
    const codes = [
      'PRICE_CHANGE_NOT_ALLOWED', 'DISCOUNT_EXCEEDS_MAX', 'PRICE_NOT_DEFINED', 'BELOW_COST_CONFIRMATION_REQUIRED',
      'BELOW_COST_NOT_ALLOWED', 'CREDIT_LIMIT_EXCEEDED', 'CREDIT_LIMIT_CONFIRMATION_REQUIRED', 'DELIVERY_ALREADY_INVOICED',
      'DELIVERY_INVOICED', 'DELIVERIES_DIFFERENT_DISCOUNTS', 'NOT_A_PROFORMA', 'PROFORMA_ALREADY_CONVERTED',
      'CREDIT_EXCEEDS_INVOICE', 'EXPIRED_LOT', 'NOT_PRINTABLE', 'NOT_A_COUNTER_SALE', 'PRINT_UNAVAILABLE', 'NOT_DRAFT',
      'NOT_VALIDATED', 'EMPTY_DOCUMENT', 'NOT_CANCELLABLE', 'SOURCE_NOT_VALIDATED', 'RETURN_EXCEEDS_INVOICED',
      'INSUFFICIENT_STOCK', 'DEPOT_NOT_ACCESSIBLE', 'INVALID_REFERENCE', 'FILE_TOO_LARGE', 'UNSUPPORTED_FORMAT', 'EMPTY_FILE',
    ]
    const frErrors = fr.errors as Record<string, string>
    const arErrors = ar.errors as Record<string, string>
    for (const code of codes) {
      expect(frErrors[code], `fr ${code}`).toBeTruthy()
      expect(arErrors[code], `ar ${code}`).toBeTruthy()
      expect(arErrors[code]).not.toBe(frErrors[code])
    }
  })
})

describe('sales editor: actions and printing', () => {
  it('the print button opens the PDF in the company default language; the menu offers FR / AR / bilingual and "sans prix" on a BL', async () => {
    backend({ 6: sale({ id: 6, docType: 'DELIVERY', status: 'VALIDATED', number: 'BL-2026-00003', paymentMethod: undefined }) })
    await open('/app/sales/deliveries/6')
    fireEvent.click(await screen.findByRole('button', { name: 'Imprimer (Bilingue)' }))
    expect(openSpy).toHaveBeenLastCalledWith('/api/sales/documents/6/pdf?lang=bilingual', '_blank', 'noopener')

    fireEvent.click(screen.getByRole('button', { name: "Autres langues d'impression" }))
    fireEvent.click(await screen.findByText('العربية'))
    expect(openSpy).toHaveBeenLastCalledWith('/api/sales/documents/6/pdf?lang=ar', '_blank', 'noopener')
    fireEvent.click(screen.getByRole('button', { name: "Autres langues d'impression" }))
    fireEvent.click(await screen.findByText('Français — sans prix'))
    expect(openSpy).toHaveBeenLastCalledWith('/api/sales/documents/6/pdf?lang=fr&prices=false', '_blank', 'noopener')
  })

  it('the print button follows the company setting (French by default) and has no "sans prix" on an invoice', async () => {
    backend({ 5: sale({ status: 'VALIDATED', number: 'FA-2026-00012' }) }, () => undefined, { ...SETTINGS, documentLanguage: 'FR' })
    await open('/app/sales/invoices/5')
    fireEvent.click(await screen.findByRole('button', { name: 'Imprimer (Français)' }))
    expect(openSpy).toHaveBeenLastCalledWith('/api/sales/documents/5/pdf?lang=fr', '_blank', 'noopener')
    fireEvent.click(screen.getByRole('button', { name: "Autres langues d'impression" }))
    expect(await screen.findByText('Bilingue')).toBeTruthy()
    expect(screen.queryByText(/sans prix/)).toBeNull()
  })

  it('proforma → "Créer BL" makes the delivery draft from it and opens it', async () => {
    const proforma = sale({ id: 8, docType: 'PROFORMA', status: 'VALIDATED', number: 'PF-2026-00002' })
    const calls = backend({ 8: proforma }, (method, url) =>
      method === 'POST' && url === '/api/sales/documents/8/convert'
        ? [201, sale({ id: 9, docType: 'DELIVERY', sourceDocumentId: 8, sourceDocumentNumber: 'PF-2026-00002' })]
        : undefined,
    )
    const { router } = await open('/app/sales/proformas/8')
    expect(await screen.findByRole('button', { name: 'Créer facture' })).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Créer BL' }))
    await waitFor(() => expect(router.state.location.pathname).toBe('/app/sales/deliveries/9'))
    expect(calls.find((c) => c.url.endsWith('/convert'))?.body).toEqual({ targetType: 'DELIVERY' })
  })

  it('BL → "Facturer": the customer\'s delivery notes not invoiced yet, the current one ticked → invoice draft', async () => {
    const bl = sale({ id: 6, docType: 'DELIVERY', status: 'VALIDATED', number: 'BL-2026-00003', paymentMethod: undefined })
    const calls = backend({ 6: bl }, (method, url) => {
      if (url === '/api/sales/deliveries/not-invoiced?customerId=3') {
        return [200, [
          { id: 6, docType: 'DELIVERY', status: 'VALIDATED', number: 'BL-2026-00003', docDate: '2026-11-14', customerId: 3, customerName: 'x', depotId: 7, movesStock: true, counterSale: false, totalHt: 300, totalTtc: 357, createdAt: '' },
          { id: 7, docType: 'DELIVERY', status: 'VALIDATED', number: 'BL-2026-00004', docDate: '2026-11-14', customerId: 3, customerName: 'x', depotId: 7, movesStock: true, counterSale: false, totalHt: 100, totalTtc: 119, createdAt: '' },
        ]]
      }
      if (method === 'POST' && url === '/api/sales/documents') return [201, sale({ id: 10, movesStock: false, deliveries: [] })]
      return undefined
    })
    const { router } = await open('/app/sales/deliveries/6')
    fireEvent.click(await screen.findByRole('button', { name: 'Facturer' }))
    const dialog = await screen.findByRole('dialog')
    const second = await within(dialog).findByRole('checkbox', { name: /BL-2026-00004/ })
    expect(within(dialog).getByRole<HTMLInputElement>('checkbox', { name: /BL-2026-00003/ }).checked).toBe(true)
    fireEvent.click(second)
    fireEvent.click(within(dialog).getByRole('button', { name: 'Créer la facture' }))
    await waitFor(() => expect(router.state.location.pathname).toBe('/app/sales/invoices/10'))
    expect(calls.find((c) => c.method === 'POST' && c.url === '/api/sales/documents')?.body).toMatchObject({
      docType: 'INVOICE',
      customerId: 3,
      deliveryIds: [6, 7],
      lines: [],
    })
  })

  it('invoice → "Créer un avoir" (retour marchandise): lines = what can still be returned, depot of the invoice', async () => {
    const invoice = sale({ status: 'VALIDATED', number: 'FA-2026-00012', lines: [serverLine(51, 2, 150, { returnedQtyBase: 0.5 })] })
    const calls = backend({ 5: invoice }, (method, url) =>
      method === 'POST' && url === '/api/sales/documents' ? [201, sale({ id: 11, docType: 'CREDIT_NOTE', sourceDocumentId: 5 })] : undefined,
    )
    const { router } = await open('/app/sales/invoices/5', MANAGER)
    fireEvent.click(await screen.findByRole('button', { name: 'Créer un avoir' }))
    const dialog = await screen.findByRole('dialog')
    expect(within(dialog).getByText('Retour marchandise')).toBeTruthy()
    await act(async () => {
      fireEvent.click(within(dialog).getByRole('button', { name: 'Créer un avoir' }))
    })
    await waitFor(() => expect(router.state.location.pathname).toBe('/app/sales/credit-notes/11'))
    expect(calls.find((c) => c.method === 'POST' && c.url === '/api/sales/documents')?.body).toMatchObject({
      docType: 'CREDIT_NOTE',
      customerId: 3,
      depotId: null,
      sourceDocumentId: 5,
      returnsGoods: true,
      lines: [{ quantity: 1.5, unitPriceHt: 150, sourceLineId: 51 }],
    })
  })

  it('a validated BL is cancelled with a reason; Arabic is right to left', async () => {
    const bl = sale({ id: 6, docType: 'DELIVERY', status: 'VALIDATED', number: 'BL-2026-00003', paymentMethod: undefined })
    const calls = backend({ 6: bl }, (_m, url) =>
      url.endsWith('/cancel') ? [200, { ...bl, status: 'CANCELLED', cancelReason: 'Erreur client' }] : undefined,
    )
    await renderRoutes(routes, '/app/sales/deliveries/6', { permissions: SELLER, language: 'ar' })
    expect(document.documentElement.dir).toBe('rtl')
    fireEvent.click(await screen.findByRole('button', { name: ar.documents.actions.cancel }))
    const dialog = await screen.findByRole('dialog')
    fireEvent.change(within(dialog).getByRole('textbox'), { target: { value: 'Erreur client' } })
    fireEvent.click(within(dialog).getByRole('button', { name: ar.documents.actions.cancelConfirm }))
    await waitFor(() => expect(calls.find((c) => c.url.endsWith('/cancel'))?.body).toEqual({ reason: 'Erreur client' }))
  })
})
