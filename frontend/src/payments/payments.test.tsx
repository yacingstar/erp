import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { formatMoney } from '../format/number'
import { changeLanguage } from '../i18n'
import SalesEditorPage from '../sales/SalesEditorPage'
import type { SalesDetail } from '../sales/types'
import { fakeBackend, renderRoutes, type FakeCall } from '../test/render'
import CashBoxesPage from './CashBoxesPage'
import InstrumentsPage from './InstrumentsPage'
import PaymentEditorPage from './PaymentEditorPage'
import StatementPage from './StatementPage'
import type { CashAccount, InstrumentItem, OpenItems, PaymentDetail, SessionReport, Statement, TreasuryAccount } from './types'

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

const OWNER = [
  'masterdata.view', 'sales.view', 'payments.view', 'payments.receive', 'payments.pay', 'payments.cancel',
  'treasury.view', 'treasury.edit', 'treasury.cash_session', 'reports.finance',
]

const account = (id: number, code: string, kind: TreasuryAccount['kind']): TreasuryAccount => ({
  id, code, name: code === 'CAISSE' ? 'Caisse principale' : `Banque ${code}`, kind, currency: 'DZD', active: true,
  balance: 0, createdAt: '2026-11-01T08:00:00Z', updatedAt: '2026-11-01T08:00:00Z', ...(kind === 'CASH' ? { depotId: 7, depotCode: 'PRIN' } : {}),
})
const ACCOUNTS = [account(9, 'CAISSE', 'CASH'), account(10, 'BNA', 'BANK'), account(11, 'BEA', 'BANK')]

// the report 20 example: opening balance 500, I4 2 000 (oldest), I3 1 000
const OPEN_ITEMS: OpenItems = {
  partnerType: 'CUSTOMER',
  partnerId: 3,
  items: [
    { type: 'OPENING_BALANCE', id: 1, docDate: '2026-08-07', dueDate: '2026-08-07', total: 500, credited: 0, paid: 0, remaining: 500 },
    { type: 'INVOICE', id: 4, number: 'FA-2026-00004', docDate: '2026-09-16', dueDate: '2026-10-16', total: 2000, credited: 0, paid: 0, remaining: 2000 },
    { type: 'INVOICE', id: 3, number: 'FA-2026-00003', docDate: '2026-10-01', dueDate: '2026-11-10', total: 1000, credited: 0, paid: 0, remaining: 1000 },
  ],
  totalRemaining: 3500,
  advances: 0,
}

const CUSTOMERS = { items: [{ id: 3, code: 'CL-1', name: 'Supérette El Amel', active: true, priceLevelId: 1, creditLimit: null }], page: 0, size: 20, totalItems: 1, totalPages: 1 }

type Extra = (method: string, url: string, body: unknown) => [number, unknown] | undefined

function backend(extra: Extra = () => undefined) {
  return fakeBackend((method, url, body) => {
    const answer = extra(method, url, body)
    if (answer !== undefined) return answer
    if (url === '/api/sales/settings') return [200, { maxDiscountPct: 0, documentLanguage: 'FR', taxRegime: 'NORMAL', stampDutyBrackets: [] }]
    if (url.startsWith('/api/masterdata/customers?')) return [200, CUSTOMERS]
    if (url.startsWith('/api/treasury/accounts?')) return [200, ACCOUNTS]
    if (url === '/api/payments/open-items?partnerType=CUSTOMER&partnerId=3') return [200, OPEN_ITEMS]
    return [404, { code: 'NOT_FOUND', message: 'x' }]
  })
}

const posts = (calls: FakeCall[], url: string) => calls.filter((c) => c.method === 'POST' && c.url === url)
const amountInput = (line: number) => screen.getByLabelText<HTMLInputElement>(`Montant affecté, ligne ${line}`)

/** Opens an antd Select (by the aria-label of its input) and clicks the option with this text. */
async function pick(label: string, option: string) {
  fireEvent.mouseDown(screen.getByLabelText(label))
  await waitFor(() => expect([...document.querySelectorAll('.ant-select-item-option')].some((o) => o.textContent === option)).toBe(true))
  const item = [...document.querySelectorAll<HTMLElement>('.ant-select-item-option')].find((o) => o.textContent === option)!
  fireEvent.click(item)
}

function detail(extra: Partial<PaymentDetail> = {}): PaymentDetail {
  return {
    id: 77, direction: 'IN', status: 'DRAFT', paymentDate: '2026-11-15', method: 'CASH', amount: 4000, currency: 'DZD',
    partner: { type: 'CUSTOMER', id: 3, code: 'CL-1', name: 'Supérette El Amel' },
    treasuryAccount: { id: 9, code: 'CAISSE', name: 'Caisse principale', kind: 'CASH' },
    allocations: [], allocated: 0, unallocated: 4000, counts: false, movements: [],
    createdAt: '2026-11-15T08:00:00Z', updatedAt: '2026-11-15T08:00:00Z', version: 1, ...extra,
  }
}

const paymentRoutes = { '/app/payments/:kind/:id': <PaymentEditorPage />, '/app/payments/:kind': <div>Liste</div> }

describe('payment editor: allocation table', () => {
  it('"Répartir automatiquement" pays the oldest due first; the rest is an advance; the draft is sent with its allocations', async () => {
    const calls = backend((method, url) => {
      if (method === 'POST' && url === '/api/payments/payments') return [201, detail()]
      if (url === '/api/payments/payments/77') return [200, detail()]
      return undefined
    })
    await renderRoutes(paymentRoutes, '/app/payments/receipts/new?partnerId=3', { permissions: OWNER })
    await waitFor(() => expect(amountInput(3)).toBeTruthy())
    expect(screen.getByText('FA-2026-00004')).toBeTruthy()
    fireEvent.change(screen.getAllByLabelText('Montant')[0], { target: { value: '4000' } })
    await waitFor(() => expect(screen.getByTestId('unallocated').textContent).toBe(formatMoney(4000)))
    fireEvent.click(screen.getByRole('button', { name: 'Répartir automatiquement' }))
    // oldest due first: opening balance 500, I4 2 000, I3 1 000; 500 left = advance
    expect(amountInput(1).value).toBe('500')
    expect(amountInput(2).value).toBe('2000')
    expect(amountInput(3).value).toBe('1000')
    expect(screen.getByTestId('allocated').textContent).toBe(formatMoney(3500))
    expect(screen.getByTestId('unallocated').textContent).toBe(formatMoney(500))
    expect(screen.getByText(/ne sont affectés à aucune facture/)).toBeTruthy()

    // a row above its remaining is refused before sending
    fireEvent.change(amountInput(3), { target: { value: '1500' } })
    expect(screen.getByText('Une ligne dépasse ce qui reste à payer sur la pièce.')).toBeTruthy()
    fireEvent.change(amountInput(3), { target: { value: '1000' } })

    // the cash box is the only CASH account: chosen by itself
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer le brouillon' }))
    await waitFor(() => expect(posts(calls, '/api/payments/payments')).toHaveLength(1))
    expect(posts(calls, '/api/payments/payments')[0].body).toMatchObject({
      direction: 'IN',
      customerId: 3,
      supplierId: null,
      method: 'CASH',
      amount: 4000,
      treasuryAccountId: 9,
      instrumentNumber: null,
      allocations: [
        { openingBalanceId: 1, amount: 500 },
        { invoiceId: 4, amount: 2000 },
        { invoiceId: 3, amount: 1000 },
      ],
    })
  })

  it('a cheque needs its number and bank; no account is asked for a cheque received', async () => {
    const calls = backend()
    await renderRoutes(paymentRoutes, '/app/payments/receipts/new?partnerId=3', { permissions: OWNER })
    await waitFor(() => expect(amountInput(1)).toBeTruthy())
    fireEvent.click(screen.getByText('Chèque'))
    await waitFor(() => expect(screen.getByLabelText('N° du chèque / de la traite')).toBeTruthy())
    expect(screen.queryByLabelText('Compte')).toBeNull()
    fireEvent.change(screen.getAllByLabelText('Montant')[0], { target: { value: '100' } })
    await waitFor(() => expect(screen.getByTestId('unallocated').textContent).toBe(formatMoney(100)))
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer le brouillon' }))
    await waitFor(() => expect(screen.getAllByText('Ce champ est obligatoire.').length).toBeGreaterThanOrEqual(2))
    expect(posts(calls, '/api/payments/payments')).toHaveLength(0)
  })

  it('"Encaisser" from an invoice: the amount is what remains on it, allocated to it', async () => {
    backend()
    await renderRoutes(paymentRoutes, '/app/payments/receipts/new?partnerId=3&invoiceId=4', { permissions: OWNER })
    await waitFor(() => expect(amountInput(2).value).toBe('2000'))
    expect(screen.getAllByLabelText<HTMLInputElement>('Montant')[0].value).toBe('2000')
    expect(amountInput(1).value).toBe('')
    expect(screen.getByTestId('unallocated').textContent).toBe(formatMoney(0))
  })

  it('a payment only prefilled by "Encaisser" is not "unsaved": leaving asks nothing (prompt 22, report 21 remark 6)', async () => {
    backend()
    const { router } = await renderRoutes(paymentRoutes, '/app/payments/receipts/new?partnerId=3&invoiceId=4', { permissions: OWNER })
    await waitFor(() => expect(amountInput(2).value).toBe('2000'))
    await router.navigate('/app/payments/receipts')
    expect(await screen.findByText('Liste')).toBeTruthy()
    expect(document.querySelector('.ant-modal-confirm')).toBeNull()
  })

  it('once the user changes something in the prefilled payment, leaving asks for confirmation', async () => {
    backend()
    const { router } = await renderRoutes(paymentRoutes, '/app/payments/receipts/new?partnerId=3&invoiceId=4', { permissions: OWNER })
    await waitFor(() => expect(amountInput(2).value).toBe('2000'))
    fireEvent.change(amountInput(2), { target: { value: '1500' } })
    void router.navigate('/app/payments/receipts')
    await waitFor(() => expect(document.querySelector('.ant-modal-confirm')).not.toBeNull())
    expect(router.state.location.pathname).toBe('/app/payments/receipts/new')
  })

  it('a validated payment with an advance: allocate it later, unallocate a row', async () => {
    const validated = detail({
      status: 'VALIDATED', number: 'RC-2026-00009', counts: true, allocated: 1000, unallocated: 500, amount: 1500,
      allocations: [{ id: 61, targetType: 'INVOICE', invoiceId: 3, number: 'FA-2026-00003', docDate: '2026-10-01', amount: 1000 }],
    })
    const calls = backend((method, url) => {
      if (url === '/api/payments/payments/77') return [200, validated]
      if (method === 'POST' && url.endsWith('/allocate')) return [200, validated]
      if (method === 'POST' && url.endsWith('/unallocate')) return [200, validated]
      return undefined
    })
    await renderRoutes(paymentRoutes, '/app/payments/receipts/77', { permissions: OWNER })
    await waitFor(() => expect(screen.getByTestId('detail-unallocated').textContent).toBe(formatMoney(500)))
    await waitFor(() => expect(amountInput(1)).toBeTruthy())
    fireEvent.click(screen.getByRole('button', { name: 'Répartir automatiquement' }))
    expect(amountInput(1).value).toBe('500') // the free 500 go to the oldest item
    fireEvent.click(screen.getByRole('button', { name: "Affecter l'avance" }))
    await waitFor(() => expect(posts(calls, '/api/payments/payments/77/allocate')).toHaveLength(1))
    expect(posts(calls, '/api/payments/payments/77/allocate')[0].body).toEqual({ allocations: [{ openingBalanceId: 1, amount: 500 }] })
    fireEvent.click(screen.getByRole('button', { name: 'Désaffecter' }))
    await waitFor(() => expect(posts(calls, '/api/payments/payments/77/unallocate')[0]?.body).toEqual({ allocationIds: [61] }))
  })
})

describe('invoices: paid status and "Encaisser"', () => {
  it('a partly paid invoice shows « Partielle », what remains, and "Encaisser" opens a payment prefilled for it', async () => {
    const invoice: SalesDetail = {
      id: 5, docType: 'INVOICE', status: 'VALIDATED', number: 'FA-2026-00005', docDate: '2026-11-14', currency: 'DZD',
      depotId: 7, depotCode: 'PRIN', customer: { id: 3, name: 'Supérette El Amel', taxRegime: 'NORMAL', tvaExempt: false },
      companyTaxRegime: 'NORMAL', priceLevelId: 1, movesStock: true, counterSale: false, paymentMethod: 'TERM',
      totals: { globalDiscountPct: 0, subtotalHt: 300, globalDiscountAmount: 0, totalHt: 300, totalTva: 57, stampDuty: 0, totalTtc: 357 },
      settlement: { creditedTtc: 0, paid: 200, remainingTtc: 157, status: 'PARTIAL' },
      taxes: [], lines: [], createdAt: '2026-11-14T08:00:00Z', updatedAt: '2026-11-14T08:00:00Z',
      version: 1,
    }
    fakeBackend((_method, url) => {
      if (url === '/api/sales/documents/5') return [200, invoice]
      if (url === '/api/sales/settings') return [200, { maxDiscountPct: 0, documentLanguage: 'FR', taxRegime: 'NORMAL', stampDutyBrackets: [] }]
      if (url.startsWith('/api/masterdata/customers?')) return [200, CUSTOMERS]
      return [404, { code: 'NOT_FOUND', message: 'x' }]
    })
    const { router } = await renderRoutes(
      { '/app/sales/:kind/:id': <SalesEditorPage />, '/app/payments/:kind/:id': <div>Paiement</div> },
      '/app/sales/invoices/5',
      { permissions: [...OWNER, 'sales.create', 'sales.validate'] },
    )
    await waitFor(() => expect(screen.getByTestId('paid-status').textContent).toBe('Partielle'))
    expect(screen.getByTestId('remaining').textContent).toBe(`Reste à payer : ${formatMoney(157)}`)
    fireEvent.click(screen.getByRole('button', { name: 'Encaisser' }))
    await waitFor(() => expect(router.state.location.pathname).toBe('/app/payments/receipts/new'))
    expect(router.state.location.search).toBe('?partnerId=3&invoiceId=5')
  })
})

describe('cheque portfolio', () => {
  const cheque = (id: number, number: string, amount: number): InstrumentItem => ({
    id, direction: 'IN', number: `RC-2026-0000${id}`, method: 'CHEQUE', paymentDate: '2026-11-10', amount, partnerId: 3,
    partnerName: 'Supérette El Amel', instrumentNumber: number, instrumentBank: 'BADR', instrumentDueDate: '2026-11-20', instrumentStatus: 'IN_HAND',
  })

  it('selects two cheques in hand and deposits them at once on the chosen bank account', async () => {
    const calls = backend((method, url) => {
      if (url.startsWith('/api/payments/instruments?')) return [200, { items: [cheque(1, 'CH-1', 1000), cheque(2, 'CH-2', 2500)], page: 0, size: 200, totalItems: 2, totalPages: 1 }]
      if (method === 'POST' && url === '/api/payments/instruments/deposit') return [200, []]
      return undefined
    })
    await renderRoutes({ '/app/payments/instruments': <InstrumentsPage /> }, '/app/payments/instruments', { permissions: OWNER })
    await waitFor(() => expect(screen.getByText('CH-2')).toBeTruthy())
    expect(calls.some((c) => c.url === '/api/payments/instruments?instrumentStatus=IN_HAND&page=0&size=200')).toBe(true)
    const deposit = screen.getByRole('button', { name: 'Remettre en banque' })
    expect(deposit.hasAttribute('disabled')).toBe(true)
    // the header checkbox selects every cheque of the tab
    fireEvent.click(document.querySelector<HTMLInputElement>('.ant-table-thead input[type="checkbox"]')!)
    await waitFor(() => expect(screen.getByTestId('selection').textContent).toBe(`2 sélectionné(s) — ${formatMoney(3500)}`))
    fireEvent.click(deposit)
    const dialog = await screen.findByRole('dialog')
    expect(within(dialog).getByText(/2 chèque\(s\) \/ traite\(s\) pour/)).toBeTruthy()
    await pick('Compte bancaire', 'BEA — Banque BEA')
    fireEvent.click(within(dialog).getByRole('button', { name: 'Remettre en banque' }))
    await waitFor(() => expect(posts(calls, '/api/payments/instruments/deposit')).toHaveLength(1))
    expect(posts(calls, '/api/payments/instruments/deposit')[0].body).toEqual({ paymentIds: [1, 2], treasuryAccountId: 11 })
  })

  it('the "Échéances proches" tab asks for the instruments due within 10 days', async () => {
    const calls = backend((_m, url) => (url.startsWith('/api/payments/instruments?') ? [200, { items: [], page: 0, size: 200, totalItems: 0, totalPages: 0 }] : undefined))
    await renderRoutes({ '/app/payments/instruments': <InstrumentsPage /> }, '/app/payments/instruments', { permissions: OWNER })
    fireEvent.click(await screen.findByText('Échéances proches (10 j)'))
    await waitFor(() => expect(calls.some((c) => c.url === '/api/payments/instruments?dueWithinDays=10&page=0&size=200')).toBe(true))
  })
})

describe('cash boxes', () => {
  const closedBox: CashAccount = { id: 9, code: 'CAISSE', name: 'Caisse principale', depotId: 7, depotCode: 'PRIN', balance: 1060 }

  it('open: the balance is proposed; another amount shows the gap that will be written', async () => {
    const calls = backend((method, url) => {
      if (url === '/api/treasury/cash-accounts') return [200, [closedBox]]
      if (url.startsWith('/api/treasury/cash-sessions?')) return [200, { items: [], page: 0, size: 20, totalItems: 0, totalPages: 0 }]
      if (method === 'POST' && url === '/api/treasury/cash-sessions') return [201, {}]
      return undefined
    })
    await renderRoutes({ '/app/payments/cash': <CashBoxesPage /> }, '/app/payments/cash', { permissions: OWNER })
    await waitFor(() => expect(screen.getByTestId('box-balance').textContent).toBe(formatMoney(1060)))
    expect(screen.getByText('Fermée')).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Ouvrir la caisse' }))
    const dialog = await screen.findByRole('dialog')
    const input = within(dialog).getByLabelText<HTMLInputElement>('Fond de caisse (espèces comptées)')
    expect(input.value).toBe('1060')
    expect(within(dialog).queryByTestId('opening-gap')).toBeNull()
    fireEvent.change(input, { target: { value: '1000' } })
    expect(within(dialog).getByTestId('opening-gap').textContent).toContain(formatMoney(-60))
    fireEvent.click(within(dialog).getByRole('button', { name: 'Ouvrir la caisse' }))
    await waitFor(() => expect(posts(calls, '/api/treasury/cash-sessions')).toHaveLength(1))
    expect(posts(calls, '/api/treasury/cash-sessions')[0].body).toEqual({ accountId: 9, openingAmount: 1000, notes: null })
  })

  it('an open session: expense, then closing with the difference shown before confirming', async () => {
    const session = {
      id: 30, accountId: 9, accountCode: 'CAISSE', accountName: 'Caisse principale', depotId: 7, status: 'OPEN' as const,
      openedAt: '2026-11-15T07:00:00Z', openingAmount: 1000, expectedAmount: 1069, openingAdjustment: 1000,
    }
    const report: SessionReport = {
      session,
      byKind: [{ kind: 'PAYMENT_IN', count: 1, total: 119 }, { kind: 'EXPENSE', count: 1, total: -50 }],
      movementsTotal: 69,
      cashSales: { count: 1, total: 119 },
      movements: [
        { id: 1, accountId: 9, accountCode: 'CAISSE', movementDate: '2026-11-15T07:00:00Z', kind: 'OTHER_IN', amount: 1000, label: 'Écart de caisse (ouverture)', reversed: false, adjustment: 'OPENING' },
        { id: 2, accountId: 9, accountCode: 'CAISSE', movementDate: '2026-11-15T08:00:00Z', kind: 'EXPENSE', amount: -50, label: 'Carburant', reversed: false },
      ],
    }
    const calls = backend((method, url) => {
      if (url === '/api/treasury/cash-accounts') return [200, [{ ...closedBox, balance: 1069, openSession: session }]]
      if (url === '/api/treasury/cash-sessions/30') return [200, report]
      if (method === 'POST' && url === '/api/treasury/movements') return [201, {}]
      if (method === 'POST' && url === '/api/treasury/cash-sessions/30/close') return [200, { ...session, status: 'CLOSED', difference: -9 }]
      return undefined
    })
    await renderRoutes({ '/app/payments/cash': <CashBoxesPage /> }, '/app/payments/cash', { permissions: OWNER })
    await waitFor(() => expect(screen.getByTestId('expected').textContent).toBe(formatMoney(1069)))
    expect(screen.getByTestId('cash-sales').textContent).toBe(`1 · ${formatMoney(119)}`)
    // the adjustment can't be cancelled, the expense can
    expect(screen.getAllByRole('button', { name: 'Annuler le mouvement' })).toHaveLength(1)

    fireEvent.click(screen.getByRole('button', { name: 'Dépense' }))
    let dialog = await screen.findByRole('dialog')
    fireEvent.change(within(dialog).getByLabelText('Libellé'), { target: { value: 'Sachets' } })
    fireEvent.change(within(dialog).getByLabelText('Montant'), { target: { value: '30' } })
    fireEvent.click(within(dialog).getByRole('button', { name: 'Enregistrer' }))
    await waitFor(() => expect(posts(calls, '/api/treasury/movements')).toHaveLength(1))
    expect(posts(calls, '/api/treasury/movements')[0].body).toEqual({ accountId: 9, kind: 'EXPENSE', amount: 30, label: 'Sachets' })
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())

    fireEvent.click(screen.getByRole('button', { name: 'Clôturer' }))
    dialog = await screen.findByRole('dialog')
    expect(within(dialog).getByTestId('close-expected').textContent).toBe(formatMoney(1069))
    await act(async () => {
      fireEvent.change(within(dialog).getByLabelText('Espèces comptées'), { target: { value: '1060' } })
    })
    expect(within(dialog).getByTestId('close-difference').textContent).toContain(formatMoney(-9))
    expect(posts(calls, '/api/treasury/cash-sessions/30/close')).toHaveLength(0) // nothing sent before confirming
    fireEvent.click(within(dialog).getByRole('button', { name: 'Clôturer' }))
    await waitFor(() => expect(posts(calls, '/api/treasury/cash-sessions/30/close')).toHaveLength(1))
    expect(posts(calls, '/api/treasury/cash-sessions/30/close')[0].body).toEqual({ countedAmount: 1060, notes: null })
  })
})

describe('statement', () => {
  it('shows the running balance of the customer, its totals, and prints it', async () => {
    const statement: Statement = {
      partnerType: 'CUSTOMER', partnerId: 3, partnerCode: 'CL-1', partnerName: 'Supérette El Amel', from: null, to: null, currency: 'DZD',
      openingBalance: 0, totalDebit: 7000, totalCredit: 2000, closingBalance: 5000,
      lines: [
        { date: '2026-10-01', kind: 'INVOICE', documentId: 3, number: 'FA-2026-00003', debit: 5000, amount: 5000, balance: 5000 },
        { date: '2026-10-05', kind: 'PAYMENT', documentId: 8, number: 'RC-2026-00008', reference: 'CH-55', method: 'CHEQUE', credit: 2000, amount: -2000, balance: 3000 },
        { date: '2026-11-02', kind: 'BOUNCE', documentId: 8, number: 'RC-2026-00008', reference: 'Provision insuffisante', debit: 2000, amount: 2000, balance: 5000 },
      ],
    }
    const calls = backend((_m, url) => (url.startsWith('/api/payments/statements/customers/3') ? [200, statement] : undefined))
    await renderRoutes({ '/app/payments/statements': <StatementPage /> }, '/app/payments/statements?partnerType=CUSTOMER&partnerId=3', { permissions: OWNER })
    await waitFor(() => expect(screen.getByTestId('statement-closing').textContent).toBe(formatMoney(5000)))
    expect(calls.some((c) => c.url === '/api/payments/statements/customers/3?')).toBe(true)
    expect(screen.getByText('Impayé')).toBeTruthy()
    expect(screen.getByText('Chèque · CH-55')).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Imprimer (Français)' }))
    expect(openSpy).toHaveBeenCalledWith('/api/payments/statements/customers/3/pdf?lang=fr', '_blank', 'noopener')
  })
})

describe('hardening sweep (prompt 24): refunds and versions', () => {
  const REFUND_ITEMS: OpenItems = {
    partnerType: 'CUSTOMER',
    partnerId: 3,
    items: [
      { type: 'CREDIT_NOTE', id: 21, number: 'AV-2026-00002', docDate: '2026-11-10', dueDate: '2026-11-10', total: 500, credited: 0, paid: 0, remaining: 500 },
      { type: 'ADVANCE', id: 30, number: 'RC-2026-00010', docDate: '2026-11-12', dueDate: '2026-11-12', total: 800, credited: 0, paid: 0, remaining: 800 },
    ],
    totalRemaining: 1300,
    advances: 800,
  }

  it('a customer refund (OUT) pays back a credit note and an advance: refund items, OUT + customerId, credit note / advance targets', async () => {
    const created = detail({ id: 90, direction: 'OUT', amount: 1100, refund: true })
    const calls = backend((method, url) => {
      if (url === '/api/payments/refund-items?partnerType=CUSTOMER&partnerId=3') return [200, REFUND_ITEMS]
      if (method === 'POST' && url === '/api/payments/payments') return [201, created]
      if (url === '/api/payments/payments/90') return [200, created]
      return undefined
    })
    await renderRoutes(paymentRoutes, '/app/payments/customer-refunds/new?partnerId=3', { permissions: OWNER })
    expect(await screen.findByText('Remboursement client', { exact: false })).toBeTruthy()
    await waitFor(() => expect(amountInput(2)).toBeTruthy())
    expect(screen.getByText('AV-2026-00002')).toBeTruthy()
    expect(screen.getByText('Avance RC-2026-00010')).toBeTruthy()
    fireEvent.change(screen.getAllByLabelText('Montant')[0], { target: { value: '1100' } })
    await waitFor(() => expect(screen.getByTestId('unallocated').textContent).toBe(formatMoney(1100)))
    fireEvent.change(amountInput(1), { target: { value: '300' } })
    fireEvent.change(amountInput(2), { target: { value: '800' } })
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer le brouillon' }))
    await waitFor(() => expect(posts(calls, '/api/payments/payments')).toHaveLength(1))
    expect(posts(calls, '/api/payments/payments')[0].body).toMatchObject({
      direction: 'OUT',
      customerId: 3,
      supplierId: null,
      amount: 1100,
      treasuryAccountId: 9,
      allocations: [
        { creditNoteId: 21, amount: 300 },
        { refundedPaymentId: 30, amount: 800 },
      ],
    })
    // the customer's invoices are not what a refund pays
    expect(calls.some((c) => c.url.startsWith('/api/payments/open-items'))).toBe(false)
  })

  it('a draft payment is saved with its version; 409 STALE_VERSION asks « recharger ? »', async () => {
    const calls = backend((method, url) => {
      if (method === 'GET' && url === '/api/payments/payments/77') return [200, detail({ version: 5 })]
      if (method === 'PUT' && url === '/api/payments/payments/77') return [409, { code: 'STALE_VERSION', message: 'x', details: {} }]
      return undefined
    })
    await renderRoutes(paymentRoutes, '/app/payments/receipts/77', { permissions: OWNER })
    await waitFor(() => expect(screen.getAllByLabelText<HTMLInputElement>('Montant')[0].value).toBe('4000'))
    fireEvent.change(screen.getAllByLabelText('Montant')[0], { target: { value: '4100' } })
    fireEvent.click(screen.getByRole('button', { name: 'Enregistrer le brouillon' }))
    const dialog = await screen.findByRole('dialog')
    expect(within(dialog).getAllByText("Ce document a été modifié par quelqu'un d'autre : recharger ?").length).toBeGreaterThan(0)
    expect(calls.find((c) => c.method === 'PUT')?.body).toMatchObject({ amount: 4100, version: 5 })
    fireEvent.click(within(dialog).getByRole('button', { name: 'Recharger' }))
    await waitFor(() => expect(screen.getAllByLabelText<HTMLInputElement>('Montant')[0].value).toBe('4000'))
  })
})
