import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { formatMoney } from '../format/number'
import { changeLanguage } from '../i18n'
import type { ProductLookupResult } from '../documents/types'
import type { ProductDetail } from '../masterdata/types'
import { fakeBackend, renderRoutes, type FakeCall } from '../test/render'
import PurchaseEditorPage from './PurchaseEditorPage'
import type { PurchaseDetail, PurchaseLine } from './types'

afterEach(async () => {
  cleanup()
  vi.unstubAllGlobals()
  await changeLanguage('fr')
})

const BUYER = ['masterdata.view', 'purchases.view', 'purchases.create', 'purchases.validate', 'purchases.cancel', 'stock.view']
const MANAGER = [...BUYER, 'masterdata.cost.view']

const product = (id: number, code: string, name: string, packagings: ProductDetail['packagings'] = []): ProductDetail => ({
  id,
  code,
  barcode: null,
  nameFr: name,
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
  packagings,
  createdAt: '2026-11-01T10:00:00Z',
  updatedAt: '2026-11-01T10:00:00Z',
  version: 1,
})
const RIZ = product(1, 'RIZ5', 'Riz 5 kg', [{ id: 20, name: 'Carton', qtyPerPackage: 12, barcode: '613000', active: true }])
const HUILE = product(2, 'HUILE', 'Huile 1 L')

const lookup = (p: ProductDetail, packaging: ProductDetail['packagings'][number] | null = null): ProductLookupResult => ({
  productId: p.id,
  code: p.code,
  barcode: null,
  nameFr: p.nameFr,
  nameAr: null,
  baseUnitId: 1,
  baseUnitCode: 'PCS',
  taxRateId: 1,
  taxRate: 19,
  matchedBy: packaging === null ? 'CODE' : 'PACKAGING_BARCODE',
  packaging,
  priceLevelId: 1,
  unitPriceHt: 999, // a SALES price: a purchase must not use it
  priceSource: 'LEVEL',
})

const serverLine = (id: number, p: ProductDetail, quantity: number, price: number, extra: Partial<PurchaseLine> = {}): PurchaseLine => ({
  id,
  lineNo: id,
  productId: p.id,
  productCode: p.code,
  description: p.nameFr,
  quantity,
  qtyBase: quantity,
  baseUnitCode: 'PCS',
  unitPriceHt: price,
  discountPct: 0,
  taxRateId: 1,
  taxRatePct: 19,
  lineTotalHt: quantity * price,
  landedCostAmount: 0,
  ...extra,
})

function doc(extra: Partial<PurchaseDetail>): PurchaseDetail {
  return {
    id: 5,
    docType: 'RECEIPT',
    status: 'DRAFT',
    docDate: '2026-11-14',
    currency: 'DZD',
    depotId: 7,
    depotCode: 'PRIN',
    supplier: { id: 3, name: 'Fournisseur Un' },
    companyTaxRegime: 'NORMAL',
    movesStock: true,
    totals: { globalDiscountPct: 0, subtotalHt: 1000, globalDiscountAmount: 0, totalHt: 1000, totalTva: 190, stampDuty: 0, totalTtc: 1190, landedCostTotal: 0 },
    taxes: [{ ratePct: 19, baseHt: 1000, tva: 190 }],
    lines: [serverLine(51, RIZ, 10, 100)],
    landedCosts: [],
    createdAt: '2026-11-14T08:00:00Z',
    updatedAt: '2026-11-14T08:00:00Z',
    version: 1,
    ...extra,
  }
}

/** Common answers (products, lookup, suppliers); `docs` = the documents GET /api/purchases/documents/{id} returns. */
function backend(docs: Record<number, PurchaseDetail>, extra: (m: string, u: string, b: unknown) => [number, unknown] | undefined = () => undefined) {
  return fakeBackend((method, url, body) => {
    const answer = extra(method, url, body)
    if (answer !== undefined) return answer
    if (url === '/api/masterdata/products/1') return [200, RIZ]
    if (url === '/api/masterdata/products/2') return [200, HUILE]
    if (url.startsWith('/api/masterdata/products/lookup?q=RIZ5')) return [200, [lookup(RIZ)]]
    if (url.startsWith('/api/masterdata/products/lookup?q=613000')) return [200, [lookup(RIZ, RIZ.packagings[0])]]
    if (url.startsWith('/api/masterdata/products/lookup?q=HUILE')) return [200, [lookup(HUILE)]]
    if (url.startsWith('/api/masterdata/products/lookup')) return [200, []]
    if (url.startsWith('/api/masterdata/suppliers?')) {
      return [200, { items: [{ id: 3, code: 'F1', name: 'Fournisseur Un', active: true }], page: 0, size: 20, totalItems: 1, totalPages: 1 }]
    }
    const match = /^\/api\/purchases\/documents\/(\d+)$/.exec(url)
    if (method === 'GET' && match !== null && docs[Number(match[1])] !== undefined) return [200, docs[Number(match[1])]]
    return [404, { code: 'NOT_FOUND', message: 'x' }]
  })
}

const editorRoutes = {
  '/app/purchases/:kind/:id': <PurchaseEditorPage />,
  '/app/purchases/:kind': <div>Liste des documents</div>,
}

function open(url: string, permissions = BUYER) {
  return renderRoutes(editorRoutes, url, { permissions })
}

const rows = () => [...document.querySelectorAll<HTMLTableRowElement>('.ant-table-tbody tr.ant-table-row')]
const scanInput = () => screen.getByLabelText('Scanner / code')
const total = (name: string) => document.querySelector(`[data-total="${name}"]`)?.textContent

async function scan(code: string) {
  const input = scanInput()
  fireEvent.change(input, { target: { value: code } })
  await act(async () => {
    // a scanner (like a keyboard) presses AND releases Enter; antd ignores a second Enter until the key is up
    fireEvent.keyDown(input, { key: 'Enter', code: 'Enter', keyCode: 13 })
    fireEvent.keyUp(input, { key: 'Enter', code: 'Enter', keyCode: 13 })
  })
}

describe('document editor: scan, keyboard, live totals', () => {
  it('a scanned code adds a line; the same product + packaging again is +1; another one is a new line', async () => {
    const calls = backend({})
    await open('/app/purchases/receipts/new')
    await scan('RIZ5')
    await waitFor(() => expect(rows()).toHaveLength(1))
    expect(rows()[0].textContent).toContain('RIZ5')
    expect(screen.getByLabelText<HTMLInputElement>('Quantité ligne 1').value).toBe('1')
    expect(screen.getByLabelText<HTMLInputElement>('Prix unitaire HT ligne 1').value).toBe('') // never the sales price
    await waitFor(() => expect(document.activeElement).toBe(scanInput()))
    expect((scanInput() as HTMLInputElement).value).toBe('')

    await scan('RIZ5')
    await waitFor(() => expect(screen.getByLabelText<HTMLInputElement>('Quantité ligne 1').value).toBe('2'))
    expect(rows()).toHaveLength(1)

    // the carton barcode: same product, OTHER packaging → a new line in cartons
    await scan('613000')
    await waitFor(() => expect(rows()).toHaveLength(2))
    await scan('HUILE')
    await waitFor(() => expect(rows()).toHaveLength(3))
    await scan('HUILE')
    await waitFor(() => expect(screen.getByLabelText<HTMLInputElement>('Quantité ligne 3').value).toBe('2'))
    expect(calls.filter((c) => c.url.includes('/lookup')).map((c) => c.url)).toHaveLength(5)

    await scan('INCONNU')
    expect(await screen.findByText('Aucun produit trouvé pour « INCONNU ».')).toBeTruthy()
  })

  it('a new line gets the last purchase price of the product in that packaging (GET /purchases/last-price)', async () => {
    const calls = backend({}, (_m, url) => {
      if (url === '/api/purchases/last-price?productId=1') {
        return [200, { found: true, productId: 1, unitPriceHt: 95.5, supplierId: 9, sameSupplier: false }]
      }
      if (url === '/api/purchases/last-price?productId=1&packagingId=20') return [200, { found: false, productId: 1, sameSupplier: false }]
      return undefined
    })
    await open('/app/purchases/receipts/new')
    await scan('RIZ5')
    await waitFor(() => expect(rows()).toHaveLength(1))
    await waitFor(() => expect(screen.getByLabelText<HTMLInputElement>('Prix unitaire HT ligne 1').value).toMatch(/^95[,.]5/))
    // +1 on the same line keeps its price, no new call
    await scan('RIZ5')
    await waitFor(() => expect(screen.getByLabelText<HTMLInputElement>('Quantité ligne 1').value).toBe('2'))
    // the carton was never bought: no default price (never the sales price of the lookup)
    await scan('613000')
    await waitFor(() => expect(rows()).toHaveLength(2))
    expect(screen.getByLabelText<HTMLInputElement>('Prix unitaire HT ligne 2').value).toBe('')
    expect(calls.filter((c) => c.url.startsWith('/api/purchases/last-price')).map((c) => c.url)).toEqual([
      '/api/purchases/last-price?productId=1',
      '/api/purchases/last-price?productId=1',
      '/api/purchases/last-price?productId=1&packagingId=20',
    ])
  })

  it('Enter moves to the next input of the line, then the next line; after the last one back to the scan field', async () => {
    backend({})
    await open('/app/purchases/receipts/new')
    await scan('RIZ5')
    await waitFor(() => expect(rows()).toHaveLength(1))
    await scan('HUILE')
    await waitFor(() => expect(rows()).toHaveLength(2))

    const qty1 = screen.getByLabelText('Quantité ligne 1')
    qty1.focus()
    fireEvent.keyDown(qty1, { key: 'Enter' })
    expect(document.activeElement).toBe(screen.getByLabelText('Prix unitaire HT ligne 1'))
    fireEvent.keyDown(screen.getByLabelText('Prix unitaire HT ligne 1'), { key: 'Enter' })
    expect(document.activeElement).toBe(screen.getByLabelText('Remise % ligne 1'))
    fireEvent.keyDown(screen.getByLabelText('Remise % ligne 1'), { key: 'Enter' })
    expect(document.activeElement).toBe(screen.getByLabelText('Quantité ligne 2'))
    fireEvent.keyDown(screen.getByLabelText('Remise % ligne 2'), { key: 'Enter' })
    expect(document.activeElement).toBe(scanInput())
  })

  it('totals are previewed while typing (the shared calculator), marked "Aperçu"', async () => {
    backend({})
    await open('/app/purchases/receipts/new')
    await scan('RIZ5')
    await waitFor(() => expect(rows()).toHaveLength(1))
    fireEvent.change(screen.getByLabelText('Quantité ligne 1'), { target: { value: '3' } })
    fireEvent.change(screen.getByLabelText('Prix unitaire HT ligne 1'), { target: { value: '33,3333' } })
    // 3 x 33.3333 = 99.9999 → 100.00; TVA 19 % = 19.00; TTC 119.00
    await waitFor(() => expect(total('totalTtc')).toBe(formatMoney(119)))
    expect(total('totalHt')).toBe(formatMoney(100))
    expect(screen.getByText('Aperçu')).toBeTruthy()
  })

  it('leaving with unsaved changes asks first', async () => {
    backend({})
    const { router } = await open('/app/purchases/receipts/new')
    await scan('RIZ5')
    await waitFor(() => expect(rows()).toHaveLength(1))
    await act(async () => {
      await router.navigate('/app/purchases/receipts')
    })
    expect((await screen.findAllByText('Abandonner les modifications ?')).length).toBeGreaterThan(0)
    expect(router.state.location.pathname).toBe('/app/purchases/receipts/new')
  })
})

describe('document editor: save, server errors, validate', () => {
  const fromOrder = doc({
    sourceDocumentId: 8,
    sourceDocumentNumber: 'BC-2026-00003',
    lines: [serverLine(51, RIZ, 2, 100, { sourceLineId: 901 }), serverLine(52, HUILE, 4, 50, { sourceLineId: 902 })],
  })

  it('a server error about one line is shown on that line row (QUANTITY_EXCEEDS_REMAINING)', async () => {
    const calls = backend({ 5: fromOrder }, (method, url) =>
      method === 'PUT' && url === '/api/purchases/documents/5'
        ? [409, { code: 'QUANTITY_EXCEEDS_REMAINING', message: 'x', details: { sourceLineId: 902, remainingQtyBase: 4, requestedQtyBase: 9 } }]
        : undefined,
    )
    await open('/app/purchases/receipts/5')
    await waitFor(() => expect(rows()).toHaveLength(2))
    fireEvent.change(screen.getByLabelText('Quantité ligne 2'), { target: { value: '9' } })
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer le brouillon' }))

    await waitFor(() => expect(rows()[1].classList.contains('line-error')).toBe(true))
    expect(within(rows()[1]).getByRole('alert').textContent).toContain('reste 4, demandé 9')
    expect(rows()[0].classList.contains('line-error')).toBe(false)
    const put = calls.find((c) => c.method === 'PUT') as FakeCall
    expect((put.body as { lines: { quantity: number; sourceLineId: number }[] }).lines).toEqual([
      expect.objectContaining({ quantity: 2, sourceLineId: 901 }),
      expect.objectContaining({ quantity: 9, sourceLineId: 902 }),
    ])
  })

  it('a depot the user may not use is shown under the depot field (DEPOT_NOT_ACCESSIBLE, Arabic too)', async () => {
    backend({ 5: doc({}) }, (method) =>
      method === 'PUT' ? [403, { code: 'DEPOT_NOT_ACCESSIBLE', message: 'x', details: { field: 'depotId', depotId: 7 } }] : undefined,
    )
    await renderRoutes(editorRoutes, '/app/purchases/receipts/5', { permissions: BUYER, language: 'ar' })
    await waitFor(() => expect(rows()).toHaveLength(1))
    fireEvent.change(screen.getByLabelText('الكمية السطر 1'), { target: { value: '11' } })
    fireEvent.click(screen.getByRole('button', { name: 'حفظ المسودة' }))
    expect(await screen.findByText('ليس لديك صلاحية على هذا المستودع.')).toBeTruthy()
    expect(document.documentElement.dir).toBe('rtl')
  })

  it('Valider: confirmation with the SERVER totals, then the new number is shown', async () => {
    const validated = doc({ status: 'VALIDATED', number: 'BR-2026-00012', validatedAt: '2026-11-14T09:00:00Z' })
    const calls = backend({ 5: doc({}) }, (method, url) =>
      method === 'POST' && url === '/api/purchases/documents/5/validate' ? [200, validated] : undefined,
    )
    await open('/app/purchases/receipts/5')
    await waitFor(() => expect(rows()).toHaveLength(1))
    expect(screen.getByTestId('document-number').textContent).toBe('(sans numéro)')

    fireEvent.click(screen.getByRole('button', { name: 'Valider' }))
    const dialog = await screen.findByRole('dialog')
    expect(within(dialog).getByText('Valider ce document ?')).toBeTruthy()
    expect(dialog.querySelector('[data-total="totalTtc"]')?.textContent).toBe(formatMoney(1190))
    expect(calls.some((c) => c.method === 'PUT')).toBe(false) // nothing changed: no save before

    fireEvent.click(within(dialog).getByRole('button', { name: 'Valider' }))
    expect((await screen.findAllByText('Numéro attribué : BR-2026-00012')).length).toBeGreaterThan(0)
    await waitFor(() => expect(screen.getByTestId('document-number').textContent).toBe('BR-2026-00012'))
    expect(screen.getAllByText('Validé').length).toBeGreaterThan(0)
    expect(screen.queryByRole('button', { name: 'Enregistrer le brouillon' })).toBeNull()
  })

  it('Valider with unsaved changes saves first and shows the totals of the saved version', async () => {
    const saved = doc({ totals: { ...doc({}).totals, totalTtc: 2380, totalHt: 2000, totalTva: 380 }, lines: [serverLine(51, RIZ, 20, 100)] })
    const calls = backend({ 5: doc({}) }, (method) => (method === 'PUT' ? [200, saved] : undefined))
    await open('/app/purchases/receipts/5')
    await waitFor(() => expect(rows()).toHaveLength(1))
    fireEvent.change(screen.getByLabelText('Quantité ligne 1'), { target: { value: '20' } })
    fireEvent.click(screen.getByRole('button', { name: 'Valider' }))
    const dialog = await screen.findByRole('dialog')
    expect(dialog.querySelector('[data-total="totalTtc"]')?.textContent).toBe(formatMoney(2380))
    expect(calls.filter((c) => c.method === 'PUT')).toHaveLength(1)
  })

  it('cancelling needs a reason', async () => {
    const calls = backend({ 5: doc({ status: 'VALIDATED', number: 'BR-2026-00012' }) }, (_method, url) =>
      url.endsWith('/cancel') ? [200, doc({ status: 'CANCELLED', number: 'BR-2026-00012', cancelReason: 'Erreur de saisie' })] : undefined,
    )
    await open('/app/purchases/receipts/5')
    fireEvent.click(await screen.findByRole('button', { name: 'Annuler le document' }))
    const dialog = await screen.findByRole('dialog')
    fireEvent.click(within(dialog).getByRole('button', { name: "Confirmer l'annulation" }))
    expect(await within(dialog).findByText('Ce champ est obligatoire.')).toBeTruthy()
    expect(calls.some((c) => c.url.endsWith('/cancel'))).toBe(false)
    fireEvent.change(within(dialog).getByRole('textbox'), { target: { value: 'Erreur de saisie' } })
    fireEvent.click(within(dialog).getByRole('button', { name: "Confirmer l'annulation" }))
    expect(await screen.findByText('Annulé : Erreur de saisie')).toBeTruthy()
    expect(calls.find((c) => c.url.endsWith('/cancel'))?.body).toEqual({ reason: 'Erreur de saisie' })
  })
})

describe('purchase types', () => {
  it('a validated order shows ordered / received / remaining; "Réceptionner" makes a reception draft with what is left', async () => {
    const order = doc({
      id: 8,
      docType: 'ORDER',
      status: 'VALIDATED',
      number: 'BC-2026-00003',
      movesStock: false,
      receptionStatus: 'PARTIALLY_RECEIVED',
      lines: [
        // 5 cartons of 12 = 60, 24 received → 36 left = 3 cartons
        serverLine(81, RIZ, 5, 400, { packagingId: 20, packagingName: 'Carton', qtyBase: 60, receivedQtyBase: 24, remainingQtyBase: 36 }),
        serverLine(82, HUILE, 10, 50, { receivedQtyBase: 10, remainingQtyBase: 0 }),
      ],
    })
    const created = doc({ id: 12, sourceDocumentId: 8, sourceDocumentNumber: 'BC-2026-00003' })
    const calls = backend({ 8: order, 12: created }, (method, url) =>
      method === 'POST' && url === '/api/purchases/documents' ? [201, created] : undefined,
    )
    const { router } = await open('/app/purchases/orders/8')
    await waitFor(() => expect(rows()).toHaveLength(2))
    expect(screen.getByText('Partielle')).toBeTruthy()
    expect(rows()[0].textContent).toContain('60 PCS')
    expect(rows()[0].textContent).toContain('24 PCS')
    expect(rows()[0].textContent).toContain('36 PCS')

    fireEvent.click(screen.getByRole('button', { name: 'Réceptionner' }))
    await waitFor(() => expect(router.state.location.pathname).toBe('/app/purchases/receipts/12'))
    const post = calls.find((c) => c.method === 'POST' && c.url === '/api/purchases/documents') as FakeCall
    expect(post.body).toMatchObject({
      docType: 'RECEIPT',
      supplierId: 3,
      depotId: 7,
      sourceDocumentId: 8,
      lines: [{ productId: 1, packagingId: 20, quantity: 3, unitPriceHt: 400, discountPct: 0, sourceLineId: 81 }],
    })
    expect(await screen.findByText('BC-2026-00003')).toBeTruthy() // the reception links its order
  })

  it('unit cost per line after validation only with masterdata.cost.view', async () => {
    const validated = doc({ status: 'VALIDATED', number: 'BR-2026-00012', lines: [serverLine(51, RIZ, 10, 100, { unitCost: 108 })] })
    backend({ 5: validated })
    await open('/app/purchases/receipts/5', MANAGER)
    expect((await screen.findAllByText('Coût unitaire')).length).toBeGreaterThan(0)
    expect(rows()[0].textContent).toContain('108,00 / PCS')
    cleanup()

    // the server leaves unitCost out without the permission; the column is not even shown
    backend({ 5: doc({ status: 'VALIDATED', number: 'BR-2026-00012' }) })
    await open('/app/purchases/receipts/5', BUYER)
    await waitFor(() => expect(rows()).toHaveLength(1))
    expect(screen.queryByText('Coût unitaire')).toBeNull()
  })

  it('a buyer without purchases.validate sees no Valider button; a viewer only reads', async () => {
    backend({ 5: doc({}) })
    await open('/app/purchases/receipts/5', ['masterdata.view', 'purchases.view', 'purchases.create'])
    await waitFor(() => expect(rows()).toHaveLength(1))
    expect(screen.queryByRole('button', { name: 'Valider' })).toBeNull()
    expect(screen.getByRole('button', { name: 'Supprimer le brouillon' })).toBeTruthy()
    cleanup()

    backend({ 5: doc({}) })
    await open('/app/purchases/receipts/5', ['masterdata.view', 'purchases.view'])
    await waitFor(() => expect(rows()).toHaveLength(1))
    expect(screen.queryByLabelText('Quantité ligne 1')).toBeNull()
    expect(screen.queryByLabelText('Scanner / code')).toBeNull()
  })
})

describe('hardening sweep (prompt 24)', () => {
  it('a draft is saved with the version it was loaded with; a stale version asks « recharger ? » and reloads', async () => {
    let version = 3
    const calls = backend({}, (method, url) => {
      if (method === 'GET' && url === '/api/purchases/documents/5') return [200, doc({ version, notes: version === 3 ? undefined : 'Changé ailleurs' })]
      if (method === 'PUT' && url === '/api/purchases/documents/5') {
        version = 4 // someone else saved it first
        return [409, { code: 'STALE_VERSION', message: 'x', details: { currentVersion: 4 } }]
      }
      return undefined
    })
    await open('/app/purchases/receipts/5')
    await waitFor(() => expect(rows()).toHaveLength(1))
    fireEvent.change(screen.getByLabelText('Quantité ligne 1'), { target: { value: '12' } })
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer le brouillon' }))
    const dialog = await screen.findByRole('dialog')
    expect(within(dialog).getAllByText("Ce document a été modifié par quelqu'un d'autre : recharger ?").length).toBeGreaterThan(0)
    expect(calls.find((c) => c.method === 'PUT')?.body).toMatchObject({ version: 3 })
    const loads = calls.filter((c) => c.method === 'GET' && c.url === '/api/purchases/documents/5').length
    fireEvent.click(within(dialog).getByRole('button', { name: 'Recharger' }))
    await waitFor(() =>
      expect(calls.filter((c) => c.method === 'GET' && c.url === '/api/purchases/documents/5').length).toBe(loads + 1),
    )
    // the screen shows the server's version again (the typed 12 is gone)
    await waitFor(() => expect(screen.getByLabelText<HTMLInputElement>('Quantité ligne 1').value).toBe('10'))
  })

  it('« Solder la commande »: a partly received order is closed with a reason and shows « Soldée »', async () => {
    const order = doc({ id: 8, docType: 'ORDER', status: 'VALIDATED', number: 'BC-2026-00009', movesStock: false, receptionStatus: 'PARTIALLY_RECEIVED' })
    const closed = { ...order, receptionStatus: 'CLOSED' as const, closeReason: 'Rupture fournisseur', version: 2 }
    const calls = backend({ 8: order }, (method, url) => (method === 'POST' && url === '/api/purchases/documents/8/close' ? [200, closed] : undefined))
    await open('/app/purchases/orders/8')
    fireEvent.click(await screen.findByRole('button', { name: 'Solder la commande' }))
    const dialog = await screen.findByRole('dialog')
    fireEvent.change(within(dialog).getByRole('textbox'), { target: { value: 'Rupture fournisseur' } })
    fireEvent.click(within(dialog).getByRole('button', { name: 'Solder la commande' }))
    expect(await screen.findByText('Soldée')).toBeTruthy()
    expect(screen.getByText('Commande soldée : Rupture fournisseur')).toBeTruthy()
    expect(calls.find((c) => c.url.endsWith('/close'))?.body).toEqual({ reason: 'Rupture fournisseur' })
    // nothing left to receive, nothing left to close
    // (the dialog's own button stays in the DOM: jsdom never ends antd's leave animation)
    const outsideDialogs = (name: string) =>
      screen.queryAllByRole('button', { name }).filter((b) => b.closest('.ant-modal') === null)
    expect(outsideDialogs('Réceptionner')).toHaveLength(0)
    expect(outsideDialogs('Solder la commande')).toHaveLength(0)
  })
})
