import { cleanup, screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { changeLanguage } from '../i18n'
import { fakeBackend, renderRoutes } from '../test/render'
import PaymentListPage from './PaymentListPage'

afterEach(async () => {
  cleanup()
  vi.unstubAllGlobals()
  await changeLanguage('fr')
})

describe('payments list', () => {
  it('a cash payment (instrument fields null, as the API sends them) shows only its method', async () => {
    const row = {
      id: 1, direction: 'IN', status: 'VALIDATED', number: 'EN-2026-00001', paymentDate: '2026-11-15', method: 'CASH',
      amount: 500, currency: 'DZD', partnerId: 3, partnerCode: 'CL-1', partnerName: 'Supérette El Amel',
      treasuryAccountId: 9, instrumentNumber: null, instrumentDueDate: null, instrumentStatus: null,
      allocated: 500, unallocated: 0, createdAt: '2026-11-15T08:00:00Z',
    }
    fakeBackend((_method, url) => {
      if (url.startsWith('/api/payments/payments?')) return [200, { items: [row], page: 0, size: 50, totalItems: 1, totalPages: 1 }]
      if (url.startsWith('/api/masterdata/customers?')) return [200, { items: [], page: 0, size: 20, totalItems: 0, totalPages: 0 }]
      if (url.startsWith('/api/treasury/accounts?')) return [200, []]
      return [404, { code: 'NOT_FOUND' }]
    })
    await renderRoutes({ '/app/payments/:kind': <PaymentListPage /> }, '/app/payments/receipts', {
      permissions: ['payments.view', 'masterdata.view', 'treasury.view'],
    })

    const cell = (await screen.findByText('EN-2026-00001')).closest('tr')!
    expect(cell.textContent).toContain('Espèces')
    expect(cell.textContent).not.toMatch(/null|instrumentStatus/)
  })
})
