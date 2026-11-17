import { cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { changeLanguage } from '../i18n'
import { EDITOR, fakeBackend, makeMe, renderScreen, VIEWER, type FakeCall } from '../test/render'
import CompanyPage from '../settings/CompanyPage'
import DepotsPage from '../settings/DepotsPage'
import StampDutyPage from '../settings/StampDutyPage'
import CustomersPage from './CustomersPage'
import FamiliesPage from './FamiliesPage'
import ProductsPage from './ProductsPage'
import ReferenceDataPage from './ReferenceDataPage'
import type { PartnerListItem, PriceGrid, ProductDetail } from './types'

afterEach(async () => {
  cleanup()
  vi.unstubAllGlobals()
  await changeLanguage('fr')
})

const page = <T,>(items: T[]) => ({ items, page: 0, size: 50, totalItems: items.length, totalPages: 1 })

const listItem = {
  id: 1,
  code: 'RIZ5',
  barcode: '6130000000012',
  nameFr: 'Riz 5 kg',
  nameAr: 'أرز 5 كغ',
  familyId: 1,
  familyName: 'Épicerie',
  baseUnitId: 1,
  baseUnitCode: 'PCS',
  taxRateId: 1,
  taxRate: 9,
  active: true,
}

const detail: ProductDetail = {
  ...listItem,
  taxRateCode: 'TVA9',
  minStock: 10,
  trackLots: false,
  trackExpiry: false,
  notes: null,
  costPrice: 12.5,
  packagings: [{ id: 20, name: 'Carton', qtyPerPackage: 12, barcode: null, active: true }],
  createdAt: '2026-11-01T10:00:00Z',
  updatedAt: '2026-11-01T10:00:00Z',
  version: 1,
}

const priceGrid: PriceGrid = {
  productId: 1,
  version: 1,
  levels: [{ id: 1, name: 'Gros', isDefault: true }],
  rows: [
    { packagingId: null, name: 'PCS', qtyPerPackage: 1, prices: [{ priceLevelId: 1, priceHt: 35.5, effectivePriceHt: 35.5 }] },
    { packagingId: 20, name: 'Carton', qtyPerPackage: 12, prices: [{ priceLevelId: 1, priceHt: null, effectivePriceHt: 426 }] },
  ],
}

/** The answers of the products screen: list, detail, and the drop-down data of the form. */
function productsBackend(extra: (method: string, url: string, body: unknown) => [number, unknown] | undefined = () => undefined) {
  return fakeBackend((method, url, body) => {
    const custom = extra(method, url, body)
    if (custom) return custom
    if (url.startsWith('/api/masterdata/products?')) return [200, page([listItem])]
    if (url === '/api/masterdata/products/1') return [200, detail]
    if (url === '/api/masterdata/products/1/prices') return [200, priceGrid]
    if (url.startsWith('/api/masterdata/families/tree')) {
      return [200, [{ id: 1, name: 'Épicerie', parentId: null, active: true, children: [] }]]
    }
    if (url.startsWith('/api/masterdata/units')) {
      return [200, [{ id: 1, code: 'PCS', nameFr: 'Pièce', nameAr: 'قطعة', active: true }]]
    }
    if (url.startsWith('/api/masterdata/tax-rates')) return [200, [{ id: 1, code: 'TVA9', name: 'TVA 9 %', rate: 9, active: true }]]
    return [404, { code: 'NOT_FOUND' }]
  })
}

/** A field of the side form (not of the list behind it, which has a "Code" column too). */
const input = (label: string) =>
  within(document.querySelector('.ant-drawer') as HTMLElement).getByLabelText(label) as HTMLInputElement
const drawerTitle = (text: string) => screen.findAllByText(text)

describe('products screen', () => {
  it('lists the products and opens one in the side form with its values', async () => {
    productsBackend()
    await renderScreen(<ProductsPage />)

    expect(await screen.findByText('Riz 5 kg')).toBeTruthy()
    expect(screen.getByRole('columnheader', { name: 'Désignation' })).toBeTruthy()
    expect(screen.getByText('9 %')).toBeTruthy()

    fireEvent.click(screen.getByText('Riz 5 kg'))
    await drawerTitle('RIZ5 — Riz 5 kg')
    await waitFor(() => expect(input('Code').value).toBe('RIZ5'))
    expect(input('Code-barres').value).toBe('6130000000012')
    expect(input('Désignation (arabe)').value).toBe('أرز 5 كغ')
    expect(input('Stock minimum').value).toBe('10')
  })

  it('shows the cost price (read-only) only when the API returns it', async () => {
    productsBackend()
    await renderScreen(<ProductsPage />)
    fireEvent.click(await screen.findByText('Riz 5 kg'))
    await drawerTitle('RIZ5 — Riz 5 kg')
    await waitFor(() => expect(input('Prix de revient (CMUP)')).toBeTruthy())
    const cost = input('Prix de revient (CMUP)')
    expect(cost.value).toBe('12,50 DA')
    expect(cost.readOnly).toBe(true)
    cleanup()

    // a user without masterdata.cost.view: the API leaves costPrice out
    const { costPrice: _hidden, ...withoutCost } = detail
    productsBackend((_m, url) => (url === '/api/masterdata/products/1' ? [200, withoutCost] : undefined))
    await renderScreen(<ProductsPage />)
    fireEvent.click(await screen.findByText('Riz 5 kg'))
    await waitFor(() => expect(input('Code').value).toBe('RIZ5'))
    expect(screen.queryByLabelText('Prix de revient (CMUP)')).toBeNull()
  })

  it('the designation column follows the language: Arabic name in Arabic', async () => {
    productsBackend()
    await renderScreen(<ProductsPage />, { language: 'ar' })
    expect(await screen.findByText('أرز 5 كغ')).toBeTruthy()
    expect(screen.queryByText('Riz 5 kg')).toBeNull()
  })

  it('a duplicate barcode from the server shows under the barcode field, on the General tab', async () => {
    const calls: FakeCall[] = productsBackend((method, url) =>
      method === 'PUT' && url === '/api/masterdata/products/1'
        ? [409, { code: 'DUPLICATE_BARCODE', message: 'x', details: { field: 'barcode', value: '6130000000099' } }]
        : undefined,
    )
    await renderScreen(<ProductsPage />)
    fireEvent.click(await screen.findByText('Riz 5 kg'))
    await waitFor(() => expect(input('Code').value).toBe('RIZ5'))

    fireEvent.change(input('Code-barres'), { target: { value: '6130000000099' } })
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer' }))

    const message = await screen.findByText('Ce code-barres est déjà utilisé.')
    expect(message.closest('.ant-form-item')?.querySelector('input#barcode')).not.toBeNull()
    const put = calls.find((call) => call.method === 'PUT')
    expect(put?.body).toMatchObject({ code: 'RIZ5', barcode: '6130000000099', nameFr: 'Riz 5 kg', baseUnitId: 1, taxRateId: 1, minStock: 10 })
  })

  it('"Nouveau" opens an empty form where packagings and prices wait for the first save', async () => {
    productsBackend()
    await renderScreen(<ProductsPage />)
    await screen.findByText('Riz 5 kg')

    fireEvent.click(screen.getByRole('button', { name: 'Nouveau produit' }))
    await drawerTitle('Nouveau produit') // the drawer title (the button has the same text)
    expect(screen.getByText(/Enregistrez d'abord le produit/)).toBeTruthy()
    expect(screen.getByRole('tab', { name: 'Conditionnements' }).getAttribute('aria-disabled')).toBe('true')
    expect(screen.getByRole('tab', { name: 'Prix' }).getAttribute('aria-disabled')).toBe('true')
  })

  it('the Conditionnements and Prix tabs show the packagings and the grid of an existing product', async () => {
    productsBackend()
    await renderScreen(<ProductsPage />)
    fireEvent.click(await screen.findByText('Riz 5 kg'))
    await drawerTitle('RIZ5 — Riz 5 kg')

    fireEvent.click(await screen.findByRole('tab', { name: 'Conditionnements' }))
    expect(await screen.findByText('Carton')).toBeTruthy()
    expect(screen.getByRole('button', { name: 'Ajouter un conditionnement' })).toBeTruthy()

    fireEvent.click(screen.getByRole('tab', { name: 'Prix' }))
    const carton = (await screen.findByLabelText('Gros — Carton')) as HTMLInputElement
    expect(carton.placeholder).toBe('= 426,00')
    expect(carton.disabled).toBe(false) // EDITOR has masterdata.prices.edit
  })

  it('without masterdata.edit: no Nouveau / Importer, the form is read-only', async () => {
    productsBackend()
    await renderScreen(<ProductsPage />, { permissions: VIEWER })
    fireEvent.click(await screen.findByText('Riz 5 kg'))
    await waitFor(() => expect(input('Code').value).toBe('RIZ5'))

    expect(screen.queryByRole('button', { name: 'Nouveau produit' })).toBeNull()
    expect(screen.queryByRole('button', { name: 'Importer' })).toBeNull()
    expect(screen.queryByRole('button', { name: 'Enregistrer' })).toBeNull()
    expect(input('Code').disabled).toBe(true)
  })

  it('with masterdata.edit the Importer button is there', async () => {
    productsBackend()
    await renderScreen(<ProductsPage />, { permissions: EDITOR })
    await screen.findByText('Riz 5 kg')
    expect(screen.getByRole('button', { name: 'Importer' })).toBeTruthy()
  })
})

describe('customers screen', () => {
  const counter: PartnerListItem = { id: 1, code: 'COMPTOIR', name: 'Client comptoir', phone: null, wilaya: null, priceLevelId: 1, creditLimit: null, active: true }
  const regular: PartnerListItem = { id: 2, code: 'C001', name: 'Épicerie Ben Ali', phone: '0550123456', wilaya: 'Alger', priceLevelId: 1, creditLimit: 150000, active: true }

  function customersBackend(extra: (method: string, url: string, body: unknown) => [number, unknown] | undefined = () => undefined) {
    return fakeBackend((method, url, body) => {
      const custom = extra(method, url, body)
      if (custom) return custom
      if (url.startsWith('/api/masterdata/customers?')) return [200, page([counter, regular])]
      if (url === '/api/masterdata/customers/1') {
        return [200, { ...counter, contactName: null, address: null, commune: null, phone2: null, email: null, rc: null, nif: null, nis: null, ai: null, taxRegime: 'NORMAL', tvaExempt: false, paymentTermsDays: 0, notes: null, counterCustomer: true }]
      }
      if (url.startsWith('/api/masterdata/price-levels')) {
        return [200, [{ id: 1, name: 'Gros', sortOrder: 0, isDefault: true, active: true }, { id: 2, name: 'Détail', sortOrder: 2, isDefault: false, active: true }]]
      }
      return [404, { code: 'NOT_FOUND' }]
    })
  }

  it('shows the credit limit ("Sans limite" when empty) and hides Archiver for COMPTOIR only', async () => {
    customersBackend()
    await renderScreen(<CustomersPage />)
    await screen.findByText('Client comptoir')
    expect(screen.getByText('Sans limite')).toBeTruthy()
    expect(screen.getByText('150 000,00 DA')).toBeTruthy() // (the text matcher treats the no-break space as a space)
    // two rows, one Archiver button: COMPTOIR has none
    expect(screen.getAllByRole('button', { name: 'Archiver' })).toHaveLength(1)
    expect(within(screen.getByText('Épicerie Ben Ali').closest('tr') as HTMLElement).getByRole('button', { name: 'Archiver' })).toBeTruthy()
  })

  it('the code of the COMPTOIR customer is read-only in the form', async () => {
    customersBackend()
    await renderScreen(<CustomersPage />)
    fireEvent.click(await screen.findByText('Client comptoir'))
    await waitFor(() => expect(input('Code').value).toBe('COMPTOIR'))
    expect(input('Code').disabled).toBe(true)
    expect(screen.getByText(/ne peut pas être modifié/)).toBeTruthy()
  })

  it('a new customer with an empty credit limit is sent with creditLimit null (no limit)', async () => {
    const calls = customersBackend((method, url) => (method === 'POST' && url === '/api/masterdata/customers' ? [201, { id: 9 }] : undefined))
    await renderScreen(<CustomersPage />)
    await screen.findByText('Client comptoir')

    fireEvent.click(screen.getByRole('button', { name: 'Nouveau client' }))
    await waitFor(() => expect(input('Plafond de crédit')).toBeTruthy())
    expect(input('Plafond de crédit').placeholder).toBe('Sans limite')
    fireEvent.change(input('Code'), { target: { value: 'C002' } })
    fireEvent.change(input('Nom / raison sociale'), { target: { value: 'Superette Sud' } })
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer' }))

    await waitFor(() => expect(calls.some((call) => call.method === 'POST')).toBe(true))
    const sent = calls.find((call) => call.method === 'POST')?.body as { creditLimit?: number | null }
    expect(sent).toMatchObject({ code: 'C002', name: 'Superette Sud', taxRegime: 'NORMAL', tvaExempt: false })
    expect(sent.creditLimit ?? null).toBeNull() // empty = no limit (never 0)
  })

  it('a credit limit is read with a comma and sent as a number', async () => {
    const calls = customersBackend((method, url) => (method === 'POST' && url === '/api/masterdata/customers' ? [201, { id: 9 }] : undefined))
    await renderScreen(<CustomersPage />)
    await screen.findByText('Client comptoir')
    fireEvent.click(screen.getByRole('button', { name: 'Nouveau client' }))
    await waitFor(() => expect(input('Plafond de crédit')).toBeTruthy())
    fireEvent.change(input('Code'), { target: { value: 'C003' } })
    fireEvent.change(input('Nom / raison sociale'), { target: { value: 'Grossiste Est' } })
    fireEvent.change(input('Plafond de crédit'), { target: { value: '150 000,5' } })
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer' }))
    await waitFor(() => expect(calls.some((call) => call.method === 'POST')).toBe(true))
    expect(calls.find((call) => call.method === 'POST')?.body).toMatchObject({ creditLimit: 150000.5 })
  })
})

describe('reference data and settings screens', () => {
  it('the default price level cannot be archived (button disabled, with the reason)', async () => {
    fakeBackend((_method, url) =>
      url.startsWith('/api/masterdata/price-levels')
        ? [200, [{ id: 1, name: 'Gros', sortOrder: 0, isDefault: true, active: true }, { id: 2, name: 'Détail', sortOrder: 2, isDefault: false, active: true }]]
        : [200, []],
    )
    await renderScreen(<ReferenceDataPage />)
    fireEvent.click(await screen.findByRole('tab', { name: 'Niveaux de prix' }))
    await screen.findByText('Détail')
    expect(screen.getByText('Par défaut')).toBeTruthy()
    const grosRow = screen.getByText('Gros').closest('tr') as HTMLElement
    const detailRow = screen.getByText('Détail').closest('tr') as HTMLElement
    expect((within(grosRow).getByRole('button', { name: 'Archiver' }) as HTMLButtonElement).disabled).toBe(true)
    expect((within(detailRow).getByRole('button', { name: 'Archiver' }) as HTMLButtonElement).disabled).toBe(false)
  })

  it('the stamp duty screen shows the Loi de Finances note and formats the amounts', async () => {
    fakeBackend(() => [
      200,
      [{ id: 1, validFrom: '2025-01-01', amountFrom: 0, amountTo: 300, ratePct: 1, minAmount: 5, active: true }, { id: 2, validFrom: '2025-01-01', amountFrom: 300, amountTo: null, ratePct: 1.5, minAmount: 0, active: true }],
    ])
    await renderScreen(<StampDutyPage />)
    expect((await screen.findAllByText('01/01/2025')).length).toBe(2)
    expect(screen.getAllByText('Barème de la Loi de Finances en vigueur, à faire valider par votre comptable.').length).toBeGreaterThan(0)
    expect(screen.getAllByText('300,00 DA')).toHaveLength(2) // end of the first bracket, start of the second
    expect(screen.getByText('Sans limite')).toBeTruthy()
    expect(screen.getByText('1,5 %')).toBeTruthy()
  })

  it('archiving the last active depot shows the LAST_ACTIVE_DEPOT message', async () => {
    fakeBackend((method, url) => {
      if (method === 'POST' && url === '/api/settings/depots/7/archive') return [409, { code: 'LAST_ACTIVE_DEPOT', message: 'x' }]
      return [200, [{ id: 7, code: 'PRIN', name: 'Dépôt principal', address: null, wilaya: 'Alger', phone: null, active: true }]]
    })
    await renderScreen(<DepotsPage />)
    await screen.findByText('Dépôt principal')

    fireEvent.click(screen.getByRole('button', { name: 'Archiver' }))
    const dialog = await waitFor(() => document.querySelector('.ant-modal-confirm') as HTMLElement)
    expect(dialog).not.toBeNull()
    fireEvent.click(within(dialog).getByRole('button', { name: 'Archiver' }))
    expect(await screen.findByText("Impossible d'archiver le dernier dépôt actif.")).toBeTruthy()
  })
})

describe('families and company screens', () => {
  const tree = [
    {
      id: 1,
      name: 'Épicerie',
      parentId: null,
      active: true,
      children: [{ id: 2, name: 'Pâtes', parentId: 1, active: true, children: [] }],
    },
  ]

  it('shows the families as a tree; clicking one edits it; "+ Sous-famille" starts a child', async () => {
    fakeBackend((_method, url) => {
      if (url.startsWith('/api/masterdata/families/tree')) return [200, tree]
      if (url === '/api/masterdata/families/2') return [200, { id: 2, name: 'Pâtes', parentId: 1, active: true }]
      return [404, { code: 'NOT_FOUND' }]
    })
    await renderScreen(<FamiliesPage />)
    expect(await screen.findByText('Épicerie')).toBeTruthy()
    expect(screen.getByText('Pâtes')).toBeTruthy() // the sub-family is shown under its parent

    fireEvent.click(screen.getByText('Pâtes'))
    await screen.findAllByText('Modifier la famille')
    await waitFor(() => expect(input('Nom').value).toBe('Pâtes'))
    cleanup()

    // "+ Sous-famille" on Épicerie: a new family whose parent is Épicerie
    fakeBackend((_method, url) => (url.startsWith('/api/masterdata/families/tree') ? [200, tree] : [404, { code: 'NOT_FOUND' }]))
    await renderScreen(<FamiliesPage />)
    await screen.findByText('Épicerie')
    fireEvent.click(screen.getAllByRole('button', { name: '+ Sous-famille' })[0])
    await screen.findAllByText('Nouvelle famille')
    const drawer = document.querySelector('.ant-drawer') as HTMLElement
    await waitFor(() => expect(within(drawer).getAllByText('Épicerie').length).toBeGreaterThan(0)) // chosen parent
  })

  it('Famille cycle error from the server is shown as an alert', async () => {
    fakeBackend((method, url) => {
      if (url.startsWith('/api/masterdata/families/tree')) return [200, tree]
      if (url === '/api/masterdata/families/1' && method === 'GET') return [200, { id: 1, name: 'Épicerie', parentId: null, active: true }]
      if (url === '/api/masterdata/families/1' && method === 'PUT') return [400, { code: 'FAMILY_CYCLE', message: 'x' }]
      return [404, { code: 'NOT_FOUND' }]
    })
    await renderScreen(<FamiliesPage />)
    fireEvent.click(await screen.findByText('Épicerie'))
    await waitFor(() => expect(input('Nom').value).toBe('Épicerie'))
    fireEvent.change(input('Nom'), { target: { value: 'Épicerie fine' } })
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer' }))
    expect(await screen.findByText(/ne peut pas être placée sous elle-même/)).toBeTruthy()
  })

  it('the company form loads the company, keeps the currency read-only and saves without it', async () => {
    const company = {
      id: 9, legalName: 'Démo Grossiste SARL', tradeName: null, legalForm: 'SARL', address: null, wilaya: 'Alger', commune: null,
      phone: null, email: null, rc: null, nif: '123', nis: null, ai: null, rib: null, bankName: null, taxRegime: 'NORMAL', currency: 'DZD',
      updatedAt: '2026-11-01T10:00:00Z',
    }
    // a save also refreshes the session (CompanyPage invalidates `me`): /api/auth/me must answer a user, not the company
    const calls = fakeBackend((method, url) =>
      url === '/api/auth/me' ? [200, makeMe(EDITOR)]
        : method === 'PUT' ? [200, { ...company, rib: '00799999000123456789' }] : [200, company])
    await renderScreen(<CompanyPage />)
    await waitFor(() => expect((screen.getByLabelText('Raison sociale') as HTMLInputElement).value).toBe('Démo Grossiste SARL'))
    const currency = screen.getByLabelText('Devise') as HTMLInputElement
    expect(currency.value).toBe('DZD')
    expect(currency.disabled).toBe(true)

    fireEvent.change(screen.getByLabelText('RIB'), { target: { value: '00799999000123456789' } })
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer' }))
    await waitFor(() => expect(calls.some((call) => call.method === 'PUT')).toBe(true))
    const put = calls.find((call) => call.method === 'PUT')
    expect(put?.url).toBe('/api/settings/company')
    expect(put?.body).toMatchObject({ legalName: 'Démo Grossiste SARL', nif: '123', rib: '00799999000123456789', taxRegime: 'NORMAL' })
    expect(put?.body).not.toHaveProperty('currency')
  })
})
